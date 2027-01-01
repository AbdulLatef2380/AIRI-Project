package com.airi.assistant.attachments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import com.airi.assistant.ai.VisionImage
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.airi.assistant.workspace.ArtifactManager
import com.airi.assistant.workspace.ArtifactProvenance
import com.airi.assistant.execution.Capability
import com.airi.assistant.execution.CapabilityStatus
import com.airi.assistant.execution.GenerationInputContract
import com.airi.assistant.execution.GenerationOutputContract
import com.airi.assistant.execution.GenerationProviderBinding
import com.airi.assistant.execution.GenerationRequest
import com.airi.assistant.execution.GenerationRequirement
import com.airi.assistant.execution.GenerationRoute
import com.airi.assistant.execution.GenerationRouteCatalog
import com.airi.assistant.execution.GenerationContractValidator
import com.airi.assistant.execution.GeneratedMediaPayload as ContractGeneratedMediaPayload
import com.airi.assistant.execution.ModelCapabilityEngine
import com.airi.assistant.execution.CompatibilityDecision
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.prefs.ExecModePreferences
import com.airi.assistant.execution.security.SecureApiKeyStore
import com.airi.assistant.R
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import org.json.JSONObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.util.concurrent.TimeUnit

/** Local, bounded image/audio transforms. No media bytes are logged or uploaded. */
data class GeneratedImagePayload(val bytes: ByteArray, val mimeType: String)

/**
 * Keeps the user's subject intact while supplying contemporary art direction
 * when the user did not provide one. This is a prompt contract, not a claim
 * that every provider will produce identical artistic results.
 */
object ImagePromptEnhancer {
    private const val DEFAULT_ART_DIRECTION =
        "contemporary masterwork, polished digital painting, intentional composition, " +
            "cinematic but natural lighting, rich yet controlled color palette, " +
            "beautiful material detail, clear focal point, refined edges, professional " +
            "editorial art direction, high detail, balanced negative space"
    private const val REALISTIC_DIRECTION =
        "photorealistic photograph, natural lighting, true-to-life materials and proportions, high detail"
    private const val DRAWING_DIRECTION =
        "hand-drawn illustration, confident linework, cohesive colors, clear focal point"
    private const val THREE_D_DIRECTION =
        "3D render, believable materials, soft studio lighting, clear depth, high detail"

    private fun style(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    // "Style: Drawing" / "الأسلوب: رسم" is what the creation-mode chip appends.
    private const val CHIP = "(?:\\bstyle|الأسلوب)\\s*:\\s*"

    private val threeD = style("\\b3[- ]?d\\b|ثلاثي(?:ة)? ال[أا]بعاد")
    private val drawing = style("$CHIP(?:drawing|رسم)|\\b(?:drawing|sketch|hand[- ]drawn|illustration)\\b|رسمة|رسم يدوي")
    private val realistic = style("\\b(?:(?:photo[- ]?)?realistic|photograph(?:y|ic)?)\\b|واقعي|فوتوغرافي")
    private val otherStyle = style(
        "\\b(?:style|watercolou?r|oil painting|painting|anime|cartoon|pixel art|minimalist|flat design|vector|line art)\\b" +
            "|بأسلوب|بنمط|ألوان مائية|زيتي|[أا]نمي|كرتون|بكسل|تصميم مسطح",
    )
    private val wantsLogo = style("\\blogos?\\b|شعار|لوغو|لوجو")

    fun enhance(userPrompt: String): String {
        val subject = userPrompt.trim()
        require(subject.isNotEmpty()) { "Image prompt must not be blank" }
        val direction = when {
            threeD.containsMatchIn(subject) -> THREE_D_DIRECTION
            drawing.containsMatchIn(subject) -> DRAWING_DIRECTION
            realistic.containsMatchIn(subject) -> REALISTIC_DIRECTION
            // A style named in other words is left exactly as the user wrote it.
            otherStyle.containsMatchIn(subject) -> null
            else -> DEFAULT_ART_DIRECTION
        }
        val logos = if (wantsLogo.containsMatchIn(subject)) "" else " logos,"
        return buildString {
            append(subject)
            if (direction != null) {
                append("\n\nArt direction: ")
                append(direction)
                append(". Honor any medium, mood, composition, aspect ratio, and style explicitly requested above.")
            }
            append("\n\nQuality constraints: Avoid blurry details, muddy colors, deformed anatomy, ")
            append("duplicated subjects, random text, watermarks,")
            append(logos)
            append(" and unnecessary borders.")
        }
    }
}

/** Provider boundary: network/provider policy stays outside artifact persistence. */
interface ImageGenerationProvider : GenerationProviderBinding {
    override val providerId: String
    val modelId: String get() = "$providerId-image-v1"
    suspend fun generate(prompt: String, width: Int, height: Int): GeneratedImagePayload

    override val routeId: String get() = "image.$providerId.v1"
    override val requirement: GenerationRequirement get() = GenerationRequirement.IMAGE
    override val descriptor
        get() = ModelCapabilityEngine.fromProvider(
            providerId = providerId,
            modelId = modelId,
            runtimeEvidence = mapOf(Capability.IMAGE_GENERATION to CapabilityStatus.SUPPORTED),
            runtimeId = providerId,
        ).copy(generationRoutes = mapOf(GenerationRequirement.IMAGE to routeId))

    override suspend fun generate(request: GenerationRequest): com.airi.assistant.execution.GeneratedMediaPayload {
        require(request.width != null && request.height != null) { "Image generation requires width and height" }
        val generated = generate(request.prompt, request.width, request.height)
        return com.airi.assistant.execution.GeneratedMediaPayload(generated.bytes, generated.mimeType)
    }

    companion object {
        val OUTPUT_MIME_TYPES = setOf("image/jpeg", "image/png", "image/webp")
    }
}

class MediaArtifactService(
    private val context: Context,
    private val artifactManager: ArtifactManager,
    private val imageProviderOverride: ImageGenerationProvider? = null,
) {
    /** Images use the chat model's provider and its saved key; no separate image service or key. */
    private fun activeImageProvider(): ImageGenerationProvider {
        imageProviderOverride?.let { return it }
        val preferences = ExecModePreferences(context)
        if (preferences.effectiveMode == ExecutionMode.LOCAL_ONLY) {
            throw IllegalStateException(context.getString(R.string.media_generation_cloud_disabled))
        }
        val active = preferences.preferredProvider
        if (!PromptMediaGenerationProviders.supports(active, GenerationRequirement.IMAGE)) {
            throw IllegalStateException(context.getString(
                R.string.media_generation_unsupported,
                context.getString(R.string.media_kind_image),
                localizedProviderName(active),
            ))
        }
        val key = SecureApiKeyStore(context).getKey(active)
            ?: throw IllegalStateException(context.getString(R.string.media_generation_key_missing, localizedProviderName(active)))
        return PromptMediaGenerationProviders.createImage(active, key)
            ?: throw IllegalStateException("The selected media provider route is unavailable.")
    }

    private fun registerImageRoute(imageGenerationProvider: ImageGenerationProvider) {
        GenerationRouteCatalog.register(
            GenerationRoute(
                id = imageGenerationProvider.routeId,
                requirement = GenerationRequirement.IMAGE,
                providerId = imageGenerationProvider.providerId,
                input = GenerationInputContract(
                    maxPromptChars = MAX_GENERATION_PROMPT_CHARS,
                    minWidth = 256,
                    maxWidth = 2048,
                    minHeight = 256,
                    maxHeight = 2048,
                    maxOutputBytes = ArtifactManager.MAX_BINARY_ARTIFACT_BYTES,
                ),
                output = GenerationOutputContract(ImageGenerationProvider.OUTPUT_MIME_TYPES),
            ),
            imageGenerationProvider,
        )
    }

    data class MediaArtifactLink(
        val artifactId: String,
        val fileName: String,
        val mimeType: String,
        val link: String,
        val downloadUri: String?,
        val size: Long = 0L,
        val sha256: String = "",
        val runId: String? = null,
        val traceId: String? = null,
        val notice: String? = null,
    ) {
        fun markdown(): String = "[$fileName]($link)"
        fun structured(): String = JSONObject().apply {
            put("artifactId", artifactId); put("fileName", fileName); put("mimeType", mimeType)
            put("size", size); put("sha256", sha256); put("preview", link)
            put("download", downloadUri ?: JSONObject.NULL); put("runId", runId ?: JSONObject.NULL)
            put("traceId", traceId ?: JSONObject.NULL)
            put("notice", notice ?: JSONObject.NULL)
            put("shareState", if (downloadUri == null) "unavailable" else "local_share_available"); put("verified", true)
        }.toString()
    }

    suspend fun processImage(
        sessionId: String,
        source: Uri,
        outputName: String = "airi-image.jpg",
        maxDimension: Int = 2048,
        quality: Int = 88,
        runId: String? = null,
        traceId: String? = null,
    ): MediaArtifactLink {
        require(maxDimension in 64..4096)
        require(quality in 1..100)
        // Read the bounds first so a camera-sized source is never decoded at full
        // resolution (bitmap pixels live on the native heap).
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(source).use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        }
        val sampleSize = ImageSampling.sampleSize(maxOf(bounds.outWidth, bounds.outHeight), maxDimension)
        // Re-encoding drops EXIF, so the rotation must be applied to the pixels.
        val orientation = runCatching {
            context.contentResolver.openInputStream(source)?.use { input ->
                ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val decodedSource = context.contentResolver.openInputStream(source).use { input ->
            BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply { inSampleSize = sampleSize })
                ?: throw IllegalArgumentException("Image could not be decoded")
        }
        val bitmap = VisionImage.rotateToUpright(decodedSource, orientation)
        return try {
            val scaled = scale(bitmap, maxDimension)
            try {
                val bytes = java.io.ByteArrayOutputStream().use { output ->
                    require(scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)) { "Image encoding failed" }
                    output.toByteArray()
                }
                val artifact = artifactManager.createBinaryArtifact(
                    sessionId = sessionId,
                    name = outputName.substringAfterLast('/').ifBlank { "airi-image.jpg" },
                    type = ArtifactManager.ArtifactType.IMAGE,
                    bytes = bytes,
                    mimeType = "image/jpeg",
                    description = "Processed image (${scaled.width}×${scaled.height})",
                    agentId = "media_processor",
                )
                check(artifactManager.verifyArtifact(artifact.id)) {
                    "Processed image artifact failed integrity verification"
                }
                link(artifact, "image/jpeg", runId, traceId)
            } finally {
                if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
            }
        } finally {
            if (bitmap != null && !bitmap.isRecycled) bitmap.recycle()
        }
    }

    /** Downloads a generated image, validates its bytes/type, then persists it locally. */
    suspend fun generateImageFromPrompt(
        sessionId: String,
        prompt: String,
        width: Int = 1024,
        height: Int = 1024,
        outputName: String = "airi-generated-image.jpg",
        runId: String? = null,
        traceId: String? = null,
    ): MediaArtifactLink {
        return com.airi.assistant.core.AiriTrace.span("image_generation", runId) {
        val imageGenerationProvider = activeImageProvider()
        registerImageRoute(imageGenerationProvider)
        val request = GenerationRequest(
            prompt = prompt,
            width = width,
            height = height,
            maxOutputBytes = ArtifactManager.MAX_BINARY_ARTIFACT_BYTES,
        )
        val admission = ModelCapabilityEngine.checkGeneration(
            imageGenerationProvider.descriptor,
            GenerationRequirement.IMAGE,
            request,
        )
        require(admission.decision != CompatibilityDecision.BLOCK) {
            admission.reason.ifBlank { "Image generation is not compatible with the configured provider" }
        }
        val registeredBinding = GenerationRouteCatalog.binding(admission.routeId, GenerationRequirement.IMAGE)
        require(registeredBinding === imageGenerationProvider) {
            "The image route is not bound to the configured provider instance"
        }
        val generated = imageGenerationProvider.generate(request)
        val bytes = generated.bytes
        val mime = generated.mimeType.substringBefore(';').lowercase()
        val route = GenerationRouteCatalog.resolve(admission.routeId, GenerationRequirement.IMAGE)
            ?: throw IllegalStateException("The image generation route became unavailable")
        GenerationContractValidator.requireValidOutput(
            route,
            ContractGeneratedMediaPayload(bytes, mime),
            request.maxOutputBytes,
        )
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096) {
            "Generated image dimensions are outside the supported range"
        }
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > 1024 || bounds.outHeight / sampleSize > 1024) sampleSize *= 2
        val decoded = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sampleSize },
        )
        require(decoded != null) { "Generated bytes are not a decodable image" }
        try {
            require(decoded.width in 1..4096 && decoded.height in 1..4096) { "Generated image dimensions are outside the supported range" }
        } finally {
            decoded.recycle()
        }
        val providerModelId = imageGenerationProvider.descriptor.modelId
        val artifact = artifactManager.createBinaryArtifact(
            sessionId = sessionId,
            name = imageFileNameForMime(outputName, mime),
            type = ArtifactManager.ArtifactType.IMAGE,
            bytes = bytes,
            mimeType = mime,
            description = "AI-generated image with contemporary art direction downloaded from provider",
            agentId = "image_generator",
            provenance = ArtifactProvenance(
                projectId = sessionId,
                toolId = "image_generator",
                modelId = providerModelId,
                summary = "provider=${imageGenerationProvider.providerId}; route=${route.id}; run=${runId?.take(40) ?: "none"}; trace=${traceId?.take(40) ?: "none"}",
            ),
        )
        check(artifactManager.verifyArtifact(artifact.id)) { "Generated image artifact was not verified on disk" }
        link(artifact, mime, runId, traceId)
        }
    }

    /** Creates a music file only through the currently selected, credentialed cloud provider. */
    suspend fun generateMusicFromPrompt(
        sessionId: String,
        prompt: String,
        outputName: String = "airi-generated-music.mp3",
        runId: String? = null,
        traceId: String? = null,
    ): MediaArtifactLink = generatePromptMedia(
        sessionId = sessionId,
        prompt = prompt,
        outputName = outputName,
        requirement = GenerationRequirement.MUSIC,
        durationSeconds = null,
        aspectRatio = null,
        runId = runId,
        traceId = traceId,
    )

    /** Creates an MP4 clip through the selected provider's video-generation API. */
    suspend fun generateVideoFromPrompt(
        sessionId: String,
        prompt: String,
        outputName: String = "airi-generated-video.mp4",
        durationSeconds: Int = 5,
        aspectRatio: String = "16:9",
        runId: String? = null,
        traceId: String? = null,
    ): MediaArtifactLink = generatePromptMedia(
        sessionId = sessionId,
        prompt = prompt,
        outputName = outputName,
        requirement = GenerationRequirement.VIDEO,
        durationSeconds = durationSeconds,
        aspectRatio = aspectRatio,
        runId = runId,
        traceId = traceId,
    )

    private suspend fun generatePromptMedia(
        sessionId: String,
        prompt: String,
        outputName: String,
        requirement: GenerationRequirement,
        durationSeconds: Int?,
        aspectRatio: String?,
        runId: String?,
        traceId: String?,
    ): MediaArtifactLink {
        return com.airi.assistant.core.AiriTrace.span("media_generation_${requirement.name}", runId) {
        val preferences = ExecModePreferences(context)
        if (preferences.effectiveMode == ExecutionMode.LOCAL_ONLY) {
            throw IllegalStateException(context.getString(R.string.media_generation_cloud_disabled))
        }
        val activeProvider = preferences.preferredProvider
        if (!PromptMediaGenerationProviders.supports(activeProvider, requirement)) {
            throw IllegalStateException(context.getString(
                R.string.media_generation_unsupported,
                if (requirement == GenerationRequirement.MUSIC) context.getString(R.string.media_kind_music) else context.getString(R.string.media_kind_video),
                localizedProviderName(activeProvider),
            ))
        }
        val key = SecureApiKeyStore(context).getKey(activeProvider)
            ?: throw IllegalStateException(context.getString(R.string.media_generation_key_missing, localizedProviderName(activeProvider)))
        val binding = PromptMediaGenerationProviders.create(activeProvider, key, requirement)
            ?: throw IllegalStateException("The selected media provider route is unavailable.")
        PromptMediaGenerationProviders.register(binding)
        val request = GenerationRequest(
            prompt = prompt,
            durationSeconds = durationSeconds,
            maxOutputBytes = ArtifactManager.MAX_BINARY_ARTIFACT_BYTES,
            aspectRatio = aspectRatio,
        )
        val admission = ModelCapabilityEngine.checkGeneration(binding.descriptor, requirement, request)
        require(admission.decision != CompatibilityDecision.BLOCK) {
            admission.reason.ifBlank { "The active provider cannot satisfy this media request." }
        }
        val routeId = admission.routeId ?: throw IllegalStateException("No media generation route is registered.")
        require(GenerationRouteCatalog.binding(routeId, requirement) === binding) {
            "The media route is not bound to the selected provider instance."
        }
        val route = GenerationRouteCatalog.resolve(routeId, requirement)
            ?: throw IllegalStateException("The media generation route became unavailable.")
        val generated = binding.generate(request)
        GenerationContractValidator.requireValidOutput(
            route,
            ContractGeneratedMediaPayload(generated.bytes, generated.mimeType),
            request.maxOutputBytes,
        )
        val isMusic = requirement == GenerationRequirement.MUSIC
        val type = if (isMusic) ArtifactManager.ArtifactType.AUDIO else ArtifactManager.ArtifactType.VIDEO
        val expectedMime = if (isMusic) generated.mimeType else "video/mp4"
        val name = mediaFileName(outputName, if (isMusic) expectedMime else "video/mp4")
        val artifact = artifactManager.createBinaryArtifact(
            sessionId = sessionId,
            name = name,
            type = type,
            bytes = generated.bytes,
            mimeType = expectedMime,
            description = if (isMusic) "AI-generated music" else "AI-generated video",
            agentId = if (isMusic) "music_generator" else "video_generator",
            provenance = ArtifactProvenance(
                projectId = sessionId,
                toolId = if (isMusic) "generate_music_from_prompt" else "generate_video_from_prompt",
                modelId = binding.descriptor.modelId,
                summary = "provider=${binding.providerId}; route=${route.id}; run=${runId?.take(40) ?: "none"}; trace=${traceId?.take(40) ?: "none"}",
            ),
        )
        check(artifactManager.verifyArtifact(artifact.id)) { "Generated media artifact was not verified on disk." }
        link(artifact, expectedMime, runId, traceId)
        }
    }

    suspend fun processAudio(
        sessionId: String,
        source: Uri,
        outputName: String = "airi-audio.m4a",
        startMs: Long = 0L,
        endMs: Long? = null,
        runId: String? = null,
        traceId: String? = null,
    ): MediaArtifactLink {
        require(startMs >= 0L)
        val input = copyToCache(source, "airi_audio_in_")
        val output = File.createTempFile("airi_audio_out_", ".bin", context.cacheDir)
        return try {
            val range = trimRange(input, startMs, endMs)
            // MP3 cannot be carried in an MP4 container; its frames are self-contained and are copied as they are.
            val mime = if (audioMime(input) == MediaFormat.MIMETYPE_AUDIO_MPEG) {
                copyMp3Frames(input, output, range)
                "audio/mpeg"
            } else {
                remuxTracks(input, output, range, audioOnly = true)
                "audio/mp4"
            }
            require(output.length() > 0L) { "Audio output was not produced" }
            require(output.length() <= ArtifactManager.MAX_BINARY_ARTIFACT_BYTES) { "Audio exceeds the 25MB safety limit" }
            val name = outputName.substringAfterLast('/').substringBeforeLast('.').ifBlank { "airi-audio" } +
                if (mime == "audio/mpeg") ".mp3" else ".m4a"
            val artifact = artifactManager.createBinaryArtifact(
                sessionId = sessionId,
                name = name,
                type = ArtifactManager.ArtifactType.AUDIO,
                bytes = output.readBytes(),
                mimeType = mime,
                description = "Processed audio (${range.describe()})",
                agentId = "media_processor",
            )
            check(artifactManager.verifyArtifact(artifact.id)) { "Audio artifact was not verified on disk" }
            link(artifact, mime, runId, traceId)
        } finally {
            input.delete()
            output.delete()
        }
    }

    suspend fun processVideo(
        sessionId: String,
        source: Uri,
        outputName: String = "airi-video.mp4",
        startMs: Long = 0L,
        endMs: Long? = null,
        runId: String? = null,
        traceId: String? = null,
    ): MediaArtifactLink {
        require(startMs >= 0L)
        val input = copyToCache(source, "airi_video_in_")
        val output = File.createTempFile("airi_video_out_", ".mp4", context.cacheDir)
        return try {
            val range = trimRange(input, startMs, endMs)
            remuxTracks(input, output, range, audioOnly = false)
            require(output.isFile && output.length() > 0L) { "Video output was not produced" }
            require(output.length() <= ArtifactManager.MAX_BINARY_ARTIFACT_BYTES) { "Video exceeds the 25MB safety limit" }
            val artifact = artifactManager.createBinaryArtifact(sessionId, outputName.substringAfterLast('/').ifBlank { "airi-video.mp4" }, ArtifactManager.ArtifactType.VIDEO, output.readBytes(), "video/mp4", "Processed video (${range.describe()})", "media_processor")
            check(artifactManager.verifyArtifact(artifact.id)) { "Video artifact was not verified on disk" }
            link(artifact, "video/mp4", runId, traceId)
        } finally { input.delete(); output.delete() }
    }

    private fun trimRange(input: File, startMs: Long, endMs: Long?): MediaTrimRange {
        val retriever = MediaMetadataRetriever()
        val durationMs = try {
            retriever.setDataSource(input.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } finally {
            retriever.release()
        }
        return MediaTrimRange.of(startMs, endMs, durationMs)
    }

    private fun videoRotation(input: File): Int {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(input.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } finally {
            retriever.release()
        }
    }

    private fun MediaExtractor.mimeOf(track: Int): String =
        getTrackFormat(track).getString(MediaFormat.KEY_MIME).orEmpty()

    private fun audioMime(input: File): String {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(input.absolutePath)
            (0 until extractor.trackCount).map { extractor.mimeOf(it) }.firstOrNull { it.startsWith("audio/") }
                ?: throw IllegalArgumentException("No audio track found")
        } finally {
            extractor.release()
        }
    }

    private fun copyMp3Frames(input: File, output: File, range: MediaTrimRange) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(input.absolutePath)
            val track = (0 until extractor.trackCount).first { extractor.mimeOf(it) == MediaFormat.MIMETYPE_AUDIO_MPEG }
            extractor.selectTrack(track)
            extractor.seekTo(range.startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val buffer = ByteBuffer.allocate(256 * 1024)
            FileOutputStream(output).use { stream ->
                while (true) {
                    val time = extractor.sampleTime
                    if (time < 0L || time >= range.endUs) break
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    if (time >= range.startUs) stream.write(buffer.array(), buffer.arrayOffset(), size)
                    extractor.advance()
                }
            }
        } finally {
            extractor.release()
        }
    }

    /** Copies the encoded samples inside [range] into an MP4 container without re-encoding. */
    private fun remuxTracks(input: File, output: File, range: MediaTrimRange, audioOnly: Boolean) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(input.absolutePath)
            // Data tracks (timed metadata and the like) are refused by the muxer, so only sound and picture are copied.
            val wanted = (0 until extractor.trackCount).filter {
                val mime = extractor.mimeOf(it)
                mime.startsWith("audio/") || (!audioOnly && mime.startsWith("video/"))
            }.let { if (audioOnly) it.take(1) else it }
            require(wanted.isNotEmpty()) { "No media tracks found" }

            // A video can only start on a key frame, so the cut moves back to the one at or before the start.
            var baseUs = range.startUs
            wanted.firstOrNull { extractor.mimeOf(it).startsWith("video/") }?.let { video ->
                extractor.selectTrack(video)
                extractor.seekTo(range.startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                baseUs = extractor.sampleTime.coerceAtLeast(0L)
                extractor.unselectTrack(video)
            }

            val created = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = created
            if (!audioOnly) created.setOrientationHint(videoRotation(input))
            var bufferSize = 2 * 1024 * 1024
            val outputTracks = wanted.associateWith { index ->
                val format = extractor.getTrackFormat(index)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    bufferSize = maxOf(bufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                created.addTrack(format)
            }
            created.start()
            wanted.forEach(extractor::selectTrack)
            extractor.seekTo(baseUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val buffer = ByteBuffer.allocate(bufferSize)
            val info = MediaCodec.BufferInfo()
            var written = 0
            while (true) {
                val track = extractor.sampleTrackIndex
                if (track < 0) break
                val time = extractor.sampleTime
                if (time >= range.endUs) {
                    // Only this track has reached the end; the others may still have samples before it.
                    extractor.unselectTrack(track)
                    continue
                }
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                if (time >= baseUs) {
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = time - baseUs
                    // MediaExtractor and MediaCodec expose different flag domains.
                    info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    created.writeSampleData(outputTracks.getValue(track), buffer, info)
                    written++
                }
                extractor.advance()
            }
            require(written > 0) { "The requested range contains no media" }
            // A muxer that cannot finish leaves a file no player can open, so this failure is not swallowed.
            created.stop()
        } finally {
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    private fun copyToCache(uri: Uri, prefix: String): File {
        val output = File.createTempFile(prefix, ".bin", context.cacheDir)
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Unable to open media URI" }
            FileOutputStream(output).use { destination ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    total += read
                    require(total <= ArtifactManager.MAX_BINARY_ARTIFACT_BYTES) { "Media exceeds the 25MB safety limit" }
                    destination.write(buffer, 0, read)
                }
            }
        }
        return output
    }

    private fun scale(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxDimension) return bitmap
        val ratio = maxDimension.toFloat() / largest.toFloat()
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true)
    }

    private fun link(artifact: ArtifactManager.Artifact, mime: String, runId: String? = null, traceId: String? = null, notice: String? = null) = MediaArtifactLink(
        artifactId = artifact.id,
        fileName = artifact.name,
        mimeType = mime,
        link = artifactManager.internalLink(artifact.id),
        downloadUri = artifactManager.downloadUri(artifact.id)?.toString(),
        size = artifact.sizeBytes,
        sha256 = artifact.contentHash,
        runId = runId,
        traceId = traceId,
        notice = notice,
    )

    private fun imageFileNameForMime(requestedName: String, mimeType: String): String {
        val extension = when (mimeType) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> throw IllegalArgumentException("Unsupported generated image MIME type")
        }
        val name = requestedName.substringAfterLast('/').substringAfterLast('\\').ifBlank { "airi-generated-image" }
        val stem = name.substringBeforeLast('.', name).ifBlank { "airi-generated-image" }
        return "$stem.$extension"
    }

    private fun mediaFileName(requestedName: String, mimeType: String): String {
        val extension = when (mimeType) {
            "audio/mpeg" -> "mp3"
            "audio/wav" -> "wav"
            "video/mp4" -> "mp4"
            else -> throw IllegalArgumentException("Unsupported generated media MIME type")
        }
        val name = requestedName.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}._-]"), "_")
            .ifBlank { "airi-generated-media" }
        val stem = name.substringBeforeLast('.', name).ifBlank { "airi-generated-media" }.take(60)
        return "$stem.$extension"
    }

    private fun localizedProviderName(provider: CloudProvider): String = when (provider) {
        CloudProvider.GEMINI -> "Google Gemini"
        CloudProvider.OPENROUTER -> "OpenRouter"
        CloudProvider.OPENAI -> "OpenAI"
        CloudProvider.ANTHROPIC -> "Anthropic Claude"
        CloudProvider.KIMI -> "Kimi"
        CloudProvider.CUSTOM -> "مخصص"
        CloudProvider.BRAVE -> "Brave Search"
    }

    companion object {
        const val MAX_GENERATION_PROMPT_CHARS = 4_000
    }
}
