package com.airi.assistant.attachments

import com.airi.assistant.execution.Capability
import com.airi.assistant.execution.CapabilityStatus
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.GeneratedMediaPayload
import com.airi.assistant.execution.GenerationInputContract
import com.airi.assistant.execution.GenerationOutputContract
import com.airi.assistant.execution.GenerationProviderBinding
import com.airi.assistant.execution.GenerationRequest
import com.airi.assistant.execution.GenerationRequirement
import com.airi.assistant.execution.GenerationRoute
import com.airi.assistant.execution.GenerationRouteCatalog
import com.airi.assistant.execution.ModelCapabilityEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Concrete, provider-specific routes for prompt-based music/video creation. */
internal object PromptMediaGenerationProviders {
    private val client = com.airi.assistant.net.SharedHttp.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(480, TimeUnit.SECONDS)
        .callTimeout(480, TimeUnit.SECONDS)
        .build()
    private const val GOOGLE_BASE = "https://generativelanguage.googleapis.com/v1beta"
    private const val OPENROUTER_BASE = "https://openrouter.ai/api/v1"
    private const val OPENAI_BASE = "https://api.openai.com/v1"
    /** Providers whose chat key can also create images. Others report it as unsupported. */
    private val IMAGE_MODELS = mapOf(
        CloudProvider.GEMINI to "gemini-nano-banana-3",
        CloudProvider.OPENAI to "gpt-image-2.6-flare",
        CloudProvider.OPENROUTER to "openai/gpt-image-2.5-flare",
    )

    fun supports(provider: CloudProvider, requirement: GenerationRequirement): Boolean = when {
        requirement == GenerationRequirement.IMAGE -> provider in IMAGE_MODELS
        provider == CloudProvider.GEMINI && requirement in setOf(GenerationRequirement.MUSIC, GenerationRequirement.VIDEO) -> true
        provider == CloudProvider.OPENROUTER && requirement == GenerationRequirement.VIDEO -> true
        else -> false
    }

    fun create(provider: CloudProvider, apiKey: String, requirement: GenerationRequirement): GenerationProviderBinding? = when {
        provider == CloudProvider.GEMINI && requirement == GenerationRequirement.MUSIC -> GoogleMediaProvider(apiKey, requirement)
        provider == CloudProvider.GEMINI && requirement == GenerationRequirement.VIDEO -> GoogleMediaProvider(apiKey, requirement)
        provider == CloudProvider.OPENROUTER && requirement == GenerationRequirement.VIDEO -> OpenRouterVideoProvider(apiKey)
        else -> null
    }

    fun createImage(provider: CloudProvider, apiKey: String): ImageGenerationProvider? =
        IMAGE_MODELS[provider]?.let { ChatProviderImage(provider, apiKey, it) }

    private class ChatProviderImage(
        private val provider: CloudProvider,
        private val apiKey: String,
        override val modelId: String,
    ) : ImageGenerationProvider {
        override val providerId = provider.name.lowercase()

        override suspend fun generate(prompt: String, width: Int, height: Int): GeneratedImagePayload {
            val text = ImagePromptEnhancer.enhance(prompt)
            val ratio = imageAspectRatio(width, height)
            val body = JSONObject().put("model", modelId)
            val response = when (provider) {
                CloudProvider.GEMINI -> JSONObject(googleRequest(
                    "$GOOGLE_BASE/interactions",
                    body.put("input", text)
                        .put("response_format", JSONObject().put("type", "image").put("aspect_ratio", ratio))
                        .toString(),
                    apiKey,
                ))
                CloudProvider.OPENAI -> JSONObject(authorizedRequest(
                    "$OPENAI_BASE/images/generations",
                    apiKey,
                    body.put("prompt", text).put("size", openAiImageSize(width, height)).toString(),
                ))
                else -> JSONObject(authorizedRequest(
                    "$OPENROUTER_BASE/images",
                    apiKey,
                    body.put("prompt", text).put("aspect_ratio", ratio).toString(),
                ))
            }
            val encoded = if (provider == CloudProvider.GEMINI) {
                findMediaOutput(response, "image")?.optString("data")
            } else {
                response.optJSONArray("data")?.optJSONObject(0)?.optString("b64_json")
            }
            if (encoded.isNullOrBlank()) throw IOException("The provider returned no image.")
            val bytes = decodeBase64Bounded(encoded)
            val mime = imageMimeType(bytes) ?: throw IOException("The provider returned an unsupported image format.")
            return GeneratedImagePayload(bytes, mime)
        }
    }

    /**
     * USD per second of 720p output from an OpenRouter `pricing_skus` map, or null when unknown.
     * Keys differ per vendor: dollars per second, cents per second, or dollars per video token.
     */
    internal fun videoPricePerSecond(skus: Map<String, String>, withAudio: Boolean): Double? {
        fun first(vararg keys: String) = keys.firstNotNullOfOrNull { skus[it]?.toDoubleOrNull() }
        val audio = if (withAudio) "with_audio" else "without_audio"
        return first("duration_seconds_${audio}_720p")
            ?: first("duration_seconds_$audio", "duration_seconds_720p", "duration_seconds")
            ?: first(
                "cents_per_video_output_second_720p", "cents_per_second_output_720p",
                "cents_per_second_output_high_720p", "cents_per_second_output",
            )?.div(100)
            // Token-priced models: tokens per second = width * height * 24 fps / 1024.
            ?: first("video_tokens")?.times(1280 * 720 * 24 / 1024)
    }

    /** Text alone must be enough: editing, upscaling and avatar models need a source file. */
    internal fun isTextToVideo(requiredInputs: List<String>, supportedTasks: List<String>): Boolean =
        requiredInputs.all { it == "text" } && (supportedTasks.isEmpty() || "generate" in supportedTasks)

    fun imageAspectRatio(width: Int, height: Int): String {
        val shape = width.toDouble() / height
        return when {
            shape > 1.2 -> "16:9"
            shape < 0.83 -> "9:16"
            else -> "1:1"
        }
    }

    fun openAiImageSize(width: Int, height: Int): String = when (imageAspectRatio(width, height)) {
        "16:9" -> "1536x1024"
        "9:16" -> "1024x1536"
        else -> "1024x1024"
    }

    fun imageMimeType(bytes: ByteArray): String? = when {
        bytes.size < 12 -> null
        bytes[0] == 0x89.toByte() && String(bytes, 1, 3, Charsets.US_ASCII) == "PNG" -> "image/png"
        bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "image/jpeg"
        String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
        else -> null
    }

    fun register(binding: GenerationProviderBinding) {
        val isMusic = binding.requirement == GenerationRequirement.MUSIC
        GenerationRouteCatalog.register(
            GenerationRoute(
                id = binding.routeId,
                requirement = binding.requirement,
                providerId = binding.providerId,
                input = GenerationInputContract(
                    maxPromptChars = 4_000,
                    minDurationSeconds = if (isMusic) null else 3,
                    maxDurationSeconds = if (isMusic) null else 15,
                    supportedAspectRatios = when {
                        isMusic -> emptySet()
                        binding.providerId == "gemini" -> setOf("16:9", "9:16")
                        else -> VIDEO_ASPECT_RATIOS
                    },
                    maxOutputBytes = MAX_OUTPUT_BYTES,
                ),
                output = GenerationOutputContract(
                    if (isMusic) setOf("audio/mpeg", "audio/wav") else setOf("video/mp4"),
                ),
                executionMode = if (!isMusic && binding.providerId == "openrouter") {
                    com.airi.assistant.execution.GenerationExecutionMode.ASYNC_JOB_POLL
                } else com.airi.assistant.execution.GenerationExecutionMode.SYNCHRONOUS,
            ),
            binding,
        )
    }

    private class GoogleMediaProvider(
        private val apiKey: String,
        override val requirement: GenerationRequirement,
    ) : GenerationProviderBinding {
        override val providerId = "gemini"
        override val routeId = if (requirement == GenerationRequirement.MUSIC) "gemini.lyria.music.v1" else "gemini.omni.video.v1"
        private val modelId = if (requirement == GenerationRequirement.MUSIC) "lyria-3.5" else "gemini-omni-1.2-flash"
        private val capability = if (requirement == GenerationRequirement.MUSIC) Capability.MUSIC_GENERATION else Capability.VIDEO_GENERATION
        override val descriptor = ModelCapabilityEngine.fromProvider(
            providerId = providerId,
            modelId = modelId,
            runtimeEvidence = mapOf(capability to CapabilityStatus.SUPPORTED),
            runtimeId = "google-gemini-media-api",
        ).copy(generationRoutes = mapOf(requirement to routeId))

        override suspend fun generate(request: GenerationRequest): GeneratedMediaPayload {
            require(request.prompt.isNotBlank() && request.prompt.length <= 4_000)
            val music = requirement == GenerationRequirement.MUSIC
            val body = JSONObject().apply {
                put("model", modelId)
                put("input", request.prompt)
                if (!music) {
                    put("response_format", JSONObject().apply {
                        put("type", "video")
                        put("delivery", "uri")
                        put("duration", "${request.durationSeconds ?: 8}s")
                        put("aspect_ratio", request.aspectRatio ?: "16:9")
                    })
                } else {
                    put("response_format", JSONObject().put("type", "audio"))
                }
            }
            val created = googleRequest("$GOOGLE_BASE/interactions", body.toString(), apiKey)
            val createdJson = JSONObject(created)
            var responseJson = createdJson
            val mediaType = if (music) "audio" else "video"
            val initialOutput = findMediaOutput(createdJson, mediaType)
            val interactionId = createdJson.optString("id")
            var attempts = 0
            while (responseJson.optString("status") in setOf("in_progress", "pending", "processing")) {
                if (interactionId.isBlank() || attempts++ >= 90) throw IOException("Google media generation did not finish in time.")
                delay(3_000)
                responseJson = JSONObject(googleRequest("$GOOGLE_BASE/interactions/${safePathSegment(interactionId)}", null, apiKey))
            }
            if (responseJson.optString("status") == "failed") throw IOException("Google media generation failed. ${MediaProviderError.detail(responseJson.toString(), apiKey)}".trim())
            val output = findMediaOutput(responseJson, mediaType) ?: initialOutput
                ?: throw IOException("Google returned no ${if (music) "audio" else "video"} output.")
            val bytes = output.optString("data").takeIf { it.isNotBlank() }?.let { decodeBase64Bounded(it) }
                ?: (output.optString("uri").takeIf { it.isNotBlank() }
                    ?: initialOutput?.optString("uri")?.takeIf { it.isNotBlank() }).let { uri ->
                    if (uri == null) return@let null
                    if (music) throw IOException("Google returned an audio URI instead of inline audio data.")
                    downloadGoogleVideo(uri, apiKey)
                }
                ?: throw IOException("Google returned an empty media result.")
            if (music) {
                require(isMp3(bytes) || isWav(bytes)) { "Google returned audio with an invalid file signature." }
                return GeneratedMediaPayload(bytes, if (isWav(bytes)) "audio/wav" else "audio/mpeg")
            } else {
                require(isMp4(bytes)) { "Google returned video with an invalid MP4 file signature." }
                return GeneratedMediaPayload(bytes, "video/mp4")
            }
        }
    }

    private class OpenRouterVideoProvider(private val apiKey: String) : GenerationProviderBinding {
        override val providerId = "openrouter"
        override val requirement = GenerationRequirement.VIDEO
        override val routeId = "openrouter.video.dynamic.v1"
        @Volatile private var selectedModelId = "openrouter-video-dynamic"
        override val descriptor
            get() = ModelCapabilityEngine.fromProvider(
                providerId = providerId,
                modelId = selectedModelId,
                runtimeEvidence = mapOf(Capability.VIDEO_GENERATION to CapabilityStatus.SUPPORTED),
                runtimeId = "openrouter-video-api",
            ).copy(generationRoutes = mapOf(requirement to routeId))

        override suspend fun generate(request: GenerationRequest): GeneratedMediaPayload {
            val duration = request.durationSeconds ?: 5
            val aspect = request.aspectRatio ?: "16:9"
            val catalog = JSONObject(authorizedRequest("$OPENROUTER_BASE/videos/models", apiKey, null))
                .optJSONArray("data") ?: throw IOException("OpenRouter returned an invalid video-model catalogue.")
            val compatible = (0 until catalog.length()).mapNotNull { catalog.optJSONObject(it) }
                .filter { model ->
                    val durations = model.optJSONArray("supported_durations")
                    val ratios = model.optJSONArray("supported_aspect_ratios")
                    val resolutions = model.optJSONArray("supported_resolutions")
                    fun strings(key: String): List<String> =
                        model.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                    isTextToVideo(strings("required_input_modalities"), strings("supported_tasks")) &&
                        durations?.containsInt(duration) == true &&
                        ratios?.containsString(aspect) == true &&
                        resolutions?.containsString("720p") == true
                }
            // A model whose price cannot be read is never picked: its cost would be unbounded.
            val selected = compatible.mapNotNull { candidate ->
                val skus = candidate.optJSONObject("pricing_skus") ?: return@mapNotNull null
                val price = videoPricePerSecond(
                    skus.keys().asSequence().associateWith { skus.optString(it) },
                    candidate.optBoolean("generate_audio"),
                ) ?: return@mapNotNull null
                candidate to price
            }.minByOrNull { it.second }?.first ?: throw IOException("OpenRouter has no video model matching ${duration}s, $aspect, and 720p. Choose another duration or aspect ratio, or use Gemini.")
            val model = selected.optString("id").takeIf(String::isNotBlank)
                ?: throw IOException("OpenRouter returned a compatible model without an identifier.")
            selectedModelId = model
            val payload = JSONObject().apply {
                put("model", model)
                put("prompt", request.prompt)
                put("duration", duration)
                put("resolution", "720p")
                put("aspect_ratio", aspect)
                if (selected.optBoolean("generate_audio")) {
                    put("generate_audio", true)
                }
            }
            val submitted = JSONObject(authorizedRequest("$OPENROUTER_BASE/videos", apiKey, payload.toString()))
            val pollUrl = submitted.optString("polling_url")
            requireOpenRouterUrl(pollUrl)
            var status = submitted
            var polls = 0
            while (status.optString("status") in setOf("pending", "queued", "in_progress")) {
                if (polls++ >= 35) throw IOException("OpenRouter video generation timed out. The request may still be processing in your provider account.")
                delay(15_000)
                status = JSONObject(authorizedRequest(pollUrl, apiKey, null))
            }
            if (status.optString("status") != "completed") throw IOException("OpenRouter video generation failed. ${MediaProviderError.detail(status.toString(), apiKey)}".trim())
            val urls = status.optJSONArray("unsigned_urls")
            val videoUrl = urls?.optString(0)?.takeIf(String::isNotBlank)
                ?: throw IOException("OpenRouter completed the job but returned no video download URL.")
            requireOpenRouterUrl(videoUrl)
            val bytes = downloadLimited(videoUrl, apiKey, "Bearer ")
            require(isMp4(bytes)) { "OpenRouter returned video with an invalid MP4 file signature." }
            return GeneratedMediaPayload(bytes, "video/mp4")
        }
    }

    private suspend fun googleRequest(url: String, json: String?, key: String): String {
        val builder = Request.Builder().url(url).header("x-goog-api-key", key)
        if (json == null) builder.get() else builder.post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
        return execute(builder.build(), key)
    }

    private suspend fun authorizedRequest(url: String, key: String, json: String?): String {
        val builder = Request.Builder().url(url).header("Authorization", "Bearer $key")
        if (json == null) builder.get() else builder.post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
        return execute(builder.build(), key)
    }

    private suspend fun execute(request: Request, key: String): String {
        val call = client.newCall(request)
        val response = call.await()
        response.use {
            if (!it.isSuccessful) {
                // Bounded read: only the start of the reply is needed for the reason.
                val error = runCatching { it.peekBody(MAX_ERROR_BYTES).string() }.getOrDefault("")
                throw IOException(MediaProviderError.http(it.code, error, key))
            }
            val body = it.body ?: throw IOException("Media provider returned an empty response.")
            return body.byteStream().use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(32 * 1024)
                var count = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    count += read
                    if (count > MAX_JSON_BYTES) throw IOException("Media provider response exceeded the safety limit.")
                    out.write(buffer, 0, read)
                }
                out.toString(Charsets.UTF_8.name())
            }
        }
    }

    private suspend fun downloadGoogleVideo(uri: String, key: String): ByteArray {
        val url = uri.toHttpUrl()
        require(url.host == "generativelanguage.googleapis.com" && url.encodedPath.startsWith("/v1beta/files/")) {
            "Google returned a video URL outside the official Gemini files API."
        }
        val fileId = url.encodedPath.substringAfterLast('/').substringBefore(':')
        require(fileId.isNotBlank())
        var ready = false
        for (attempt in 0 until 60) {
            val status = JSONObject(googleRequest("$GOOGLE_BASE/files/${safePathSegment(fileId)}", null, key))
                .optString("state").uppercase()
            if (status == "ACTIVE") { ready = true; break }
            if (status == "FAILED") throw IOException("Google video file processing failed.")
            delay(2_000)
        }
        if (!ready) throw IOException("Google video file was not ready for download in time.")
        return downloadLimited(uri, key, "x-goog-api-key ")
    }

    private suspend fun downloadLimited(url: String, key: String, authPrefix: String): ByteArray {
        val parsed = url.toHttpUrl()
        val builder = Request.Builder().url(parsed)
        when (authPrefix) {
            "Bearer " -> builder.header("Authorization", "Bearer $key")
            "x-goog-api-key " -> builder.header("x-goog-api-key", key)
        }
        val response = client.newCall(builder.get().build()).await()
        response.use {
            if (!it.isSuccessful) {
                val error = runCatching { it.peekBody(MAX_ERROR_BYTES).string() }.getOrDefault("")
                throw IOException("Media download failed. ${MediaProviderError.http(it.code, error, key)}")
            }
            val type = it.body?.contentType()?.toString()?.substringBefore(';')?.lowercase().orEmpty()
            if (type.isNotBlank() && type !in setOf("video/mp4", "application/octet-stream")) {
                throw IOException("Media provider returned an unexpected download content type.")
            }
            val input = it.body?.byteStream() ?: throw IOException("Media download returned no data.")
            return input.use { stream ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_OUTPUT_BYTES) throw IOException("Generated media exceeds AIRI's 25 MB safety limit.")
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }
    }

    private fun findMediaOutput(root: JSONObject, type: String): JSONObject? {
        root.optJSONObject("output_$type")?.let { return it }
        root.optJSONArray("steps")?.let { steps ->
            for (i in 0 until steps.length()) {
                val contents = steps.optJSONObject(i)?.optJSONArray("content") ?: continue
                for (j in 0 until contents.length()) {
                    val item = contents.optJSONObject(j) ?: continue
                    if (item.optString("type").equals(type, true)) return item
                }
            }
        }
        root.optJSONArray("output")?.let { items ->
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                if (item.optString("type").equals(type, true)) return item
            }
        }
        return null
    }

    private fun decodeBase64Bounded(value: String): ByteArray {
        require(value.length <= MAX_BASE64_CHARS) { "Generated media exceeds AIRI's safety limit." }
        val decoded = try { Base64.getDecoder().decode(value) } catch (_: IllegalArgumentException) {
            throw IOException("Provider returned malformed base64 media data.")
        }
        if (decoded.size > MAX_OUTPUT_BYTES) throw IOException("Generated media exceeds AIRI's 25 MB safety limit.")
        return decoded
    }

    private fun isMp3(bytes: ByteArray) = bytes.size > 3 &&
        ((bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) ||
            (bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0))
    private fun isWav(bytes: ByteArray) = bytes.size >= 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" && String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE"
    private fun isMp4(bytes: ByteArray) = bytes.size >= 12 && String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp"

    private fun requireOpenRouterUrl(value: String) {
        val url = value.toHttpUrl()
        require(url.isHttps && url.host == "openrouter.ai" && url.encodedPath.startsWith("/api/v1/videos/")) {
            "OpenRouter returned a URL outside its official video API."
        }
    }

    private fun safePathSegment(value: String): String {
        require(value.matches(Regex("[A-Za-z0-9._-]{1,200}"))) { "Provider returned an invalid resource identifier." }
        return value
    }

    private fun JSONArray.containsInt(value: Int) = (0 until length()).any { optInt(it, Int.MIN_VALUE) == value }
    private fun JSONArray.containsString(value: String) = (0 until length()).any { optString(it) == value }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) continuation.resume(response) else response.close()
            }
        })
        continuation.invokeOnCancellation { cancel() }
    }

    private const val MAX_OUTPUT_BYTES = 25L * 1024L * 1024L
    private const val MAX_JSON_BYTES = 40L * 1024L * 1024L
    private const val MAX_ERROR_BYTES = 16L * 1024
    private const val MAX_BASE64_CHARS = 36 * 1024 * 1024
    private val VIDEO_ASPECT_RATIOS = setOf("16:9", "9:16", "1:1", "4:3", "3:4", "3:2", "2:3", "21:9", "9:21")
}
