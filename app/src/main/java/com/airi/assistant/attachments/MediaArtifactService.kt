package com.airi.assistant.attachments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.tasks.await
import android.util.Base64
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
    private const val DEFAULT_NEGATIVE_DIRECTION =
        "Avoid blurry details, muddy colors, deformed anatomy, duplicated subjects, " +
            "random text, watermarks, logos, and unnecessary borders."

    fun enhance(userPrompt: String): String {
        val subject = userPrompt.trim()
        require(subject.isNotEmpty()) { "Image prompt must not be blank" }
        return buildString {
            append(subject)
            append("\n\nArt direction: ")
            append(DEFAULT_ART_DIRECTION)
            append(". Honor any medium, mood, composition, aspect ratio, and style explicitly requested above.")
            append("\nQuality constraints: ")
            append(DEFAULT_NEGATIVE_DIRECTION)
        }
    }
}

/** Provider boundary: network/provider policy stays outside artifact persistence. */
interface ImageGenerationProvider : GenerationProviderBinding {
    override val providerId: String
    val modelId: String get() = "$providerId-image-v1"
    suspend fun generate(prompt: String, width: Int, height: Int): GeneratedImagePayload

    override val routeId: String get() = IMAGE_ROUTE_ID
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
        const val IMAGE_ROUTE_ID = "image.pollinations.v1"
        val OUTPUT_MIME_TYPES = setOf("image/jpeg", "image/png", "image/webp")
    }
}

class PollinationsImageGenerationProvider(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build(),
) : ImageGenerationProvider {
    override val providerId: String = "pollinations"
    override val modelId: String = "black-forest-labs/flux.1.1-pro"

    override suspend fun generate(prompt: String, width: Int, height: Int): GeneratedImagePayload {
        val encoded = java.net.URLEncoder.encode(ImagePromptEnhancer.enhance(prompt), "UTF-8")
        val encodedModel = java.net.URLEncoder.encode(modelId, "UTF-8")
        val url = "https://gen.pollinations.ai/image/$encoded?model=$encodedModel&width=$width&height=$height&nologo=true"
        val request = Request.Builder().url(url).get().build()
        return client.newCall(request).awaitCancellable().use { response ->
            require(response.isSuccessful) { "Image provider returned HTTP ${response.code}" }
            val body = response.body ?: throw IllegalStateException("Image provider returned no body")
            val mime = body.contentType()?.toString()?.substringBefore(';').orEmpty().lowercase()
            require(mime in ImageGenerationProvider.OUTPUT_MIME_TYPES) { "Image provider returned unsupported content type" }
            val bytes = java.io.ByteArrayOutputStream().use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        total += read
                        require(total <= ArtifactManager.MAX_BINARY_ARTIFACT_BYTES) {
                            "Generated image exceeds the binary artifact safety limit"
                        }
                        output.write(buffer, 0, read)
                    }
                }
                output.toByteArray()
            }
            GeneratedImagePayload(bytes, mime)
        }
    }

    private suspend fun Call.awaitCancellable(): Response = suspendCancellableCoroutine { continuation ->
        enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) continuation.resume(response) else response.close()
            }
        })
        continuation.invokeOnCancellation { cancel() }
    }
}

/** Production image boundary: key, quota and upstream request stay server-side. */
class AiriImageGenerationProvider(
    private val functions: Lazy<FirebaseFunctions> = lazy { FirebaseFunctions.getInstance() },
) : ImageGenerationProvider {
    override val providerId: String = "airi"
    override val modelId: String = "black-forest-labs/flux.1-schnell"

    override suspend fun generate(prompt: String, width: Int, height: Int): GeneratedImagePayload {
        require(prompt.isNotBlank() && prompt.length <= MediaArtifactService.MAX_GENERATION_PROMPT_CHARS)
        require(width in 256..2048 && height in 256..2048)
        val result = functions.value.getHttpsCallable("generateImageArtifact").call(
            mapOf(
                "prompt" to ImagePromptEnhancer.enhance(prompt),
                "width" to width,
                "height" to height,
            ),
        ).await()
        val data = result.getData() as? Map<*, *>
            ?: throw IOException("Image mediator returned an invalid response")
        val mime = data["mimeType"]?.toString()?.lowercase()
            ?.takeIf { it in ImageGenerationProvider.OUTPUT_MIME_TYPES }
            ?: throw IOException("Image mediator returned an unsupported content type")
        val encoded = data["bytesBase64"]?.toString().orEmpty()
        val bytes = runCatching { Base64.decode(encoded, Base64.DEFAULT) }
            .getOrElse { throw IOException("Image mediator returned invalid image data") }
        require(bytes.isNotEmpty() && bytes.size <= ArtifactManager.MAX_BINARY_ARTIFACT_BYTES) {
            "Generated image exceeds the binary artifact safety limit"
        }
        return GeneratedImagePayload(bytes, mime)
    }
}

class MediaArtifactService(
    private val context: Context,
    private val artifactManager: ArtifactManager,
    private val imageGenerationProvider: ImageGenerationProvider = AiriImageGenerationProvider(),
    private val executionContext: ArtifactExecutionContext? = null,
) {
    /** Stable, user-actionable failures from prompt media admission. */
    class MediaGenerationFailure(
        val failureCode: String,
        message: String,
    ) : IllegalStateException(message)

    private fun provenance(projectId: String, toolId: String, modelId: String? = null, summary: String) =
        ArtifactProvenance(
            projectId = projectId,
            taskId = executionContext?.taskId,
            runId = executionContext?.runId,
            stepId = executionContext?.stepId,
            toolId = toolId,
            modelId = modelId,
            summary = summary,
        )

    init {
        GenerationRouteCatalog.register(
            GenerationRoute(
                id = ImageGenerationProvider.IMAGE_ROUTE_ID,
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
        val operation: String = "processed_local",
    ) {
        fun markdown(): String = "[$fileName]($link)"
        fun structured(): String = JSONObject().apply {
            put("artifactId", artifactId); put("fileName", fileName); put("mimeType", mimeType)
            put("size", size); put("sha256", sha256); put("preview", link)
            put("download", downloadUri ?: JSONObject.NULL); put("runId", runId ?: JSONObject.NULL)
            put("traceId", traceId ?: JSONObject.NULL)
            put("notice", notice ?: JSONObject.NULL)
            put("shareState", if (downloadUri == null) "unavailable" else "available"); put("verified", true)
            put("operation", operation); put("artifactScope", "local_workspace"); put("publicationState", "not_published")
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
        val bitmap = context.contentResolver.openInputStream(source).use { input ->
            BitmapFactory.decodeStream(input) ?: throw IllegalArgumentException("Image could not be decoded")
        }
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
                    provenance = provenance(sessionId, "media_processor", summary = "Processed local image"),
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
            provenance = provenance(
                sessionId,
                "image_generator",
                providerModelId,
                "provider=${imageGenerationProvider.providerId}; route=${route.id}; run=${runId?.take(40) ?: "none"}; trace=${traceId?.take(40) ?: "none"}",
            ),
        )
        check(artifactManager.verifyArtifact(artifact.id)) { "Generated image artifact was not verified on disk" }
        return link(artifact, mime, runId, traceId, operation = "generated_from_prompt")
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
        val preferences = ExecModePreferences(context)
        if (preferences.effectiveMode == ExecutionMode.LOCAL_ONLY) {
            throw MediaGenerationFailure(
                "media_generation_cloud_disabled",
                context.getString(R.string.media_generation_cloud_disabled),
            )
        }
        val activeProvider = preferences.preferredProvider
        if (!PromptMediaGenerationProviders.supports(activeProvider, requirement)) {
            throw MediaGenerationFailure(
                "media_generation_unsupported",
                context.getString(
                    R.string.media_generation_unsupported,
                    if (requirement == GenerationRequirement.MUSIC) context.getString(R.string.media_kind_music) else context.getString(R.string.media_kind_video),
                    localizedProviderName(activeProvider),
                ),
            )
        }
        val key = SecureApiKeyStore(context).getKey(activeProvider)
            ?: throw MediaGenerationFailure(
                "media_generation_key_missing",
                context.getString(R.string.media_generation_key_missing, localizedProviderName(activeProvider)),
            )
        val binding = PromptMediaGenerationProviders.create(activeProvider, key, requirement)
            ?: throw MediaGenerationFailure(
                "media_generation_unsupported",
                context.getString(
                    R.string.media_generation_unsupported,
                    if (requirement == GenerationRequirement.MUSIC) context.getString(R.string.media_kind_music) else context.getString(R.string.media_kind_video),
                    localizedProviderName(activeProvider),
                ),
            )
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
            provenance = provenance(
                sessionId,
                if (isMusic) "generate_music_from_prompt" else "generate_video_from_prompt",
                binding.descriptor.modelId,
                "provider=${binding.providerId}; route=${route.id}; run=${runId?.take(40) ?: "none"}; trace=${traceId?.take(40) ?: "none"}",
            ),
        )
        check(artifactManager.verifyArtifact(artifact.id)) { "Generated media artifact was not verified on disk." }
        return link(
            artifact,
            expectedMime,
            runId,
            traceId,
            context.getString(R.string.media_generation_cost_notice, localizedProviderName(activeProvider)),
            operation = "generated_from_prompt",
        )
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
        val output = File.createTempFile("airi_audio_out_", ".m4a", context.cacheDir)
        return try {
            val durationMs = MediaMetadataRetriever().run {
                setDataSource(input.absolutePath)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            }
            val end = (endMs ?: durationMs).coerceAtMost(durationMs)
            require(end > startMs) { "Audio range is empty" }
            remuxAudio(input, output, startMs * 1000L, end * 1000L)
            require(output.length() <= ArtifactManager.MAX_BINARY_ARTIFACT_BYTES) { "Audio exceeds the 25MB safety limit" }
            val artifact = artifactManager.createBinaryArtifact(
                sessionId = sessionId,
                name = outputName.substringAfterLast('/').ifBlank { "airi-audio.m4a" },
                type = ArtifactManager.ArtifactType.AUDIO,
                bytes = output.readBytes(),
                mimeType = "audio/mp4",
                description = "Processed audio (${startMs}–${end} ms)",
                agentId = "media_processor",
                provenance = provenance(sessionId, "media_processor", summary = "Processed local audio"),
            )
            link(artifact, "audio/mp4", runId, traceId)
        } finally {
            input.delete()
            output.delete()
        }
    }

    suspend fun processVideo(sessionId: String, source: Uri, outputName: String = "airi-video.mp4", runId: String? = null, traceId: String? = null): MediaArtifactLink {
        val input = copyToCache(source, "airi_video_in_")
        val output = File.createTempFile("airi_video_out_", ".mp4", context.cacheDir)
        return try {
            remuxTracks(input, output)
            require(output.isFile && output.length() > 0L) { "Video output was not produced" }
            require(output.length() <= ArtifactManager.MAX_BINARY_ARTIFACT_BYTES) { "Video exceeds the 25MB safety limit" }
            val artifact = artifactManager.createBinaryArtifact(sessionId, outputName.substringAfterLast('/').ifBlank { "airi-video.mp4" }, ArtifactManager.ArtifactType.VIDEO, output.readBytes(), "video/mp4", "Processed video", "media_processor", provenance(sessionId, "media_processor", summary = "Processed local video"))
            check(artifactManager.verifyArtifact(artifact.id)) { "Video artifact was not verified on disk" }
            link(artifact, "video/mp4", runId, traceId)
        } finally { input.delete(); output.delete() }
    }

    private fun remuxTracks(input: File, output: File) {
        val extractor = MediaExtractor(); var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(input.absolutePath)
            require(extractor.trackCount > 0) { "No media tracks found" }
            val createdMuxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = createdMuxer
            val tracks = (0 until extractor.trackCount).associateWith { createdMuxer.addTrack(extractor.getTrackFormat(it)) }
            createdMuxer.start(); (0 until extractor.trackCount).forEach(extractor::selectTrack)
            val buffer = ByteBuffer.allocate(512 * 1024); val info = MediaCodec.BufferInfo()
            while (true) {
                val track = extractor.sampleTrackIndex; if (track < 0) break
                buffer.clear(); val size = extractor.readSampleData(buffer, 0); if (size <= 0) break
                info.offset = 0; info.size = size; info.presentationTimeUs = extractor.sampleTime
                info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                createdMuxer.writeSampleData(tracks.getValue(track), buffer, info); extractor.advance()
            }
        } finally { runCatching { muxer?.stop() }; runCatching { muxer?.release() }; extractor.release() }
    }

    private fun remuxAudio(input: File, output: File, startUs: Long, endUs: Long) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(input.absolutePath)
            val audioTrack = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: throw IllegalArgumentException("No audio track found")
            extractor.selectTrack(audioTrack)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxerTrack = muxer.addTrack(extractor.getTrackFormat(audioTrack))
            muxer.start()
            val buffer = ByteBuffer.allocate(256 * 1024)
            val info = android.media.MediaCodec.BufferInfo()
            while (true) {
                val timestamp = extractor.sampleTime
                if (timestamp < 0L || timestamp > endUs) break
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size <= 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = timestamp - startUs
                // MediaExtractor and MediaCodec expose different flag domains.
                // Only the sync/key-frame semantic is valid for MediaMuxer.
                info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(muxerTrack, buffer, info)
                extractor.advance()
            }
        } finally {
            runCatching { muxer?.stop() }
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

    private fun link(artifact: ArtifactManager.Artifact, mime: String, runId: String? = null, traceId: String? = null, notice: String? = null, operation: String = "processed_local") = MediaArtifactLink(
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
        operation = operation,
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
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "airi-generated-media" }
        val stem = name.substringBeforeLast('.', name).ifBlank { "airi-generated-media" }.take(80)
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
