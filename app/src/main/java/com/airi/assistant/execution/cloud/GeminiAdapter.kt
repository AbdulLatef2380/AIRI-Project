package com.airi.assistant.execution.cloud

import android.util.Log
import com.airi.assistant.execution.AttachmentDeliveryStage
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.CompletionMetadata
import com.airi.assistant.execution.security.SecureApiKeyStore
import com.airi.assistant.execution.CloudProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection

private val GEMINI_BLOCKING_FINISH_REASONS = setOf(
    "SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII", "IMAGE_SAFETY"
)

/**
 * Gemini streaming adapter — multi-turn REST implementation.
 *
 * The Gemini API is stateless. Every request must carry the full conversation
 * history in `contents` with alternating user/model role entries. Previously
 * only the current user message was sent, breaking every second prompt.
 *
 * [ExecutionRequest.conversationHistory] carries prior turns. "assistant" role
 * is mapped to "model" per the Gemini API specification.
 */
class GeminiAdapter(
    private val keyStore: SecureApiKeyStore,
    /** Stable Google alias; avoids shipping a version that may not be enabled for a key. */
    private val model:    String = DEFAULT_MODEL,
    private val transport: CloudHttpTransport = DefaultCloudHttpTransport
) : CloudProviderAdapter {

    override val providerId: String = "gemini"
    override val structuredOutputTransport: StructuredOutputTransport = StructuredOutputTransport.JSON_SCHEMA
    override val isAvailable: Boolean get() = keyStore.hasKey(CloudProvider.GEMINI)

    override suspend fun streamGenerate(
        request: ExecutionRequest,
        onToken: suspend (String) -> Unit,
        onUsage: suspend (Int, Int) -> Unit
    ): CloudProviderAdapter.AdapterResult = withContext(Dispatchers.IO) {

        request.attachmentTrace?.setProvider(CloudProvider.GEMINI)
        val apiKey = keyStore.getKey(CloudProvider.GEMINI)
            ?: return@withContext CloudProviderAdapter.AdapterResult.Failure(
                error = "No Gemini API key configured",
                errorType = CloudErrorType.UNAUTHORIZED,
                retryable = false
            )

        StructuredOutputJson.validationError(request)?.let { error ->
            return@withContext CloudProviderAdapter.AdapterResult.Failure(
                error = error,
                errorType = CloudErrorType.INVALID_REQUEST,
                retryable = false,
            )
        }

        // Keep credentials out of URLs: proxies, logs and diagnostics commonly
        // retain request URLs. Gemini supports x-goog-api-key authentication.
        val url  = "$BASE_URL/models/$model:streamGenerateContent?alt=sse"
        val trace = request.attachmentTrace
        val attachmentIds = (request.imageParts.map { it.attachmentId } +
            request.inlineDataParts.map { it.attachmentId }).filter { it.isNotBlank() }
        val hasNativeParts = request.imageParts.isNotEmpty() || request.inlineDataParts.isNotEmpty()
        if (hasNativeParts && !GeminiPayloadContract.containsNonEmptyInlineContent(request)) {
            trace?.reject("Gemini attachment payload contained an invalid MIME type or Base64 value.")
            return@withContext CloudProviderAdapter.AdapterResult.Failure(
                error = "Gemini attachment payload is malformed or empty",
                errorType = CloudErrorType.INVALID_REQUEST,
                retryable = false,
            )
        }
        val body = buildRequestBody(request)
        trace?.mark(AttachmentDeliveryStage.PROVIDER_PAYLOAD_BUILT, attachmentIds)
        attachmentIds.forEach { id ->
            val encodedLength = request.imageParts.firstOrNull { it.attachmentId == id }?.base64Data?.length
                ?: request.inlineDataParts.firstOrNull { it.attachmentId == id }?.base64Data?.length
                ?: 0
            if (encodedLength > 0 && body.contains("\"data\":\"") &&
                GeminiPayloadContract.containsNonEmptyInlineContent(request)) {
                trace?.markPayloadContainsContent(id, encodedLength.toLong())
            }
        }

        Log.d(TAG, "streamGenerate model=$model " +
            "history=${request.conversationHistory.size} prompt_chars=${request.prompt.length}")

        var conn: HttpURLConnection? = null
        var connWatcher: kotlinx.coroutines.Job? = null
        val fullText       = StringBuilder()
        val nativeCalls    = mutableListOf<NativeToolCallWire.Call>()
        var lastPayload    = ""
            var promptTokens   = 0
            var completeTokens = 0
            var finishReason: String? = null
        val startMs        = System.currentTimeMillis()

        try {
            conn = transport.open(url).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                // A function call arrives whole, after generation: the socket can stay quiet for
                // minutes. A 90s timeout would restart the same generation again and again.
                readTimeout    = if (request.toolDefinitions.isNotEmpty()) TOOL_READ_TIMEOUT_MS else READ_TIMEOUT_MS
                doOutput       = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            // readLine() blocks independently of coroutine cancellation; close
            // this request's connection when its owning job is cancelled.
            connWatcher = watchConnectionForCancellation(requireNotNull(conn))
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            trace?.mark(AttachmentDeliveryStage.HTTP_REQUEST_DISPATCHED, attachmentIds)

            val httpCode = conn.responseCode
            trace?.mark(AttachmentDeliveryStage.PROVIDER_RESPONSE_RECEIVED, attachmentIds)
            if (httpCode !in 200..299) {
                trace?.markProviderResponse(false, attachmentIds)
                val errBody = conn.errorStream?.bufferedReader()?.readText() ?: "HTTP $httpCode"
                ProviderFailureDiagnostics.record(httpCode, errBody)
                val mapped  = CloudErrorMapper.map(httpCode, errBody, retryAfterHeader = conn.getHeaderField("Retry-After"))
                Log.w(TAG, "CLOUD_HTTP_FAILURE provider=gemini code=$httpCode errorType=${mapped.type}")
                return@withContext CloudProviderAdapter.AdapterResult.Failure(
                    error = mapped.message, errorType = mapped.type,
                    retryable = mapped.retryable, httpCode = httpCode,
                    retryAfterMs = mapped.retryAfterMs
                )
            }

            var sawTerminal = false
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    ensureActive()
                    val raw = line!!.trim()
                    if (!raw.startsWith("data:")) continue
                    val payload = raw.removePrefix("data:").trim()
                    if (payload.isBlank() || payload == "[DONE]") continue
                    lastPayload = payload
                    val event = GeminiSseParser.parse(payload)
                    if (event.malformed) {
                        return@withContext CloudProviderAdapter.AdapterResult.Failure(
                            error = "Malformed Gemini stream event",
                            errorType = CloudErrorType.UNKNOWN,
                            retryable = false,
                            httpCode = 200,
                        )
                    }
                    if (event.promptBlocked) {
                        return@withContext CloudProviderAdapter.AdapterResult.Failure(
                            error = "Gemini blocked the request by content policy",
                            errorType = CloudErrorType.CONTENT_FILTERED,
                            retryable = false,
                            httpCode = 200,
                        )
                    }
                    if (event.hasError) {
                        val mapped = CloudErrorMapper.mapStructuredProviderError(
                            code = event.errorCode,
                            status = event.errorStatus,
                            retryAfterMs = event.retryAfterMs,
                            provider = "gemini",
                        )
                        return@withContext CloudProviderAdapter.AdapterResult.Failure(
                            error = mapped.message,
                            errorType = mapped.type,
                            retryable = mapped.retryable,
                            httpCode = 200,
                            retryAfterMs = mapped.retryAfterMs,
                        )
                    }
                    if (event.finishReason?.uppercase()?.let { it in GEMINI_BLOCKING_FINISH_REASONS } == true) {
                        return@withContext CloudProviderAdapter.AdapterResult.Failure(
                            error = "Gemini blocked the response by content policy",
                            errorType = CloudErrorType.CONTENT_FILTERED,
                            retryable = false,
                            httpCode = 200,
                        )
                    }
                    if (event.terminal) sawTerminal = true
                    if (!event.finishReason.isNullOrBlank()) finishReason = event.finishReason
                    val token = event.text
                    if (token.isNotEmpty()) { fullText.append(token); onToken(token) }
                    event.toolCalls.forEach { call ->
                        nativeCalls += NativeToolCallWire.Call(call.name, call.argumentsJson, thoughtSignature = call.thoughtSignature)
                    }
                    event.promptTokens?.let { promptTokens = it }
                    event.completionTokens?.let { completeTokens = it }
                }
            }

            if (!sawTerminal) {
                return@withContext CloudProviderAdapter.AdapterResult.Failure(
                    error = "Gemini stream ended before a terminal finish reason",
                    errorType = CloudErrorType.CONNECTION_LOST,
                    retryable = fullText.isEmpty(),
                    httpCode = -2,
                )
            }

            if (nativeCalls.isNotEmpty()) {
                val wire = NativeToolCallWire.encode(nativeCalls)
                onToken(wire)
                trace?.markProviderResponse(true, attachmentIds)
                onUsage(promptTokens, completeTokens)
                return@withContext CloudProviderAdapter.AdapterResult.Success(
                    fullText = wire,
                    latencyMs = System.currentTimeMillis() - startMs,
                    promptTokens = promptTokens,
                    completionTokens = completeTokens,
                    executedModelId = model,
                    completion = CompletionMetadata.fromProvider(providerId, finishReason),
                )
            }
            if (fullText.isBlank()) {
                trace?.markProviderResponse(false, attachmentIds)
                emptyAnswerFailure(finishReason)?.let { return@withContext it }
                val mapped = CloudErrorMapper.map(200, lastPayload)
                return@withContext CloudProviderAdapter.AdapterResult.Failure(
                    error = if (mapped.type == CloudErrorType.UNKNOWN) "Provider returned no text" else mapped.message,
                    errorType = mapped.type,
                    retryable = mapped.retryable,
                    httpCode = 200
                )
            }
            trace?.markProviderResponse(true, attachmentIds)
            trace?.snapshot()?.forEach { evidence ->
                Log.i(
                    TAG,
                    "ATTACHMENT_DELIVERY id=${evidence.attachmentId} " +
                        "status=${evidence.status} transport=${evidence.transport} " +
                        "stages=${evidence.stages} bytes=${evidence.bytesIncluded}",
                )
            }
            onUsage(promptTokens, completeTokens)
            val latency = System.currentTimeMillis() - startMs
            Log.i(TAG, "complete: ${fullText.length} chars ${promptTokens}p+${completeTokens}c ${latency}ms")
            CloudProviderAdapter.AdapterResult.Success(
                fullText = fullText.toString(), latencyMs = latency,
                promptTokens = promptTokens, completionTokens = completeTokens,
                executedModelId = model,
                completion = CompletionMetadata.fromProvider(providerId, finishReason),
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: java.net.SocketTimeoutException) {
            // A watcher-triggered disconnect surfaces here; report cancellation, not a provider error.
            currentCoroutineContext().ensureActive()
            val m = CloudErrorMapper.map(-1, e.message ?: "timeout")
            CloudProviderAdapter.AdapterResult.Failure(m.message, m.type, m.retryable, -1)
        } catch (e: java.io.IOException) {
            // A watcher-triggered disconnect surfaces here; report cancellation, not a provider error.
            currentCoroutineContext().ensureActive()
            val m = CloudErrorMapper.map(-2, e.message ?: "io error")
            CloudProviderAdapter.AdapterResult.Failure(m.message, m.type, m.retryable, -2)
        } finally {
            connWatcher?.cancel()
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    /** Why Gemini finished without any text or tool call, when its finish reason says so. */
    private fun emptyAnswerFailure(finishReason: String?): CloudProviderAdapter.AdapterResult.Failure? =
        when (finishReason?.uppercase()) {
            // The model produced an unreadable tool call; the same request usually succeeds on a new try.
            "MALFORMED_FUNCTION_CALL" -> CloudProviderAdapter.AdapterResult.Failure(
                error = "Gemini produced an invalid tool call",
                errorType = CloudErrorType.TEMPORARY_OVERLOAD,
                retryable = true,
                httpCode = 200,
            )
            "RECITATION" -> CloudProviderAdapter.AdapterResult.Failure(
                error = "Gemini stopped the answer because it repeated protected material",
                errorType = CloudErrorType.CONTENT_FILTERED,
                retryable = false,
                httpCode = 200,
            )
            else -> null
        }

    private fun buildRequestBody(req: ExecutionRequest): String = buildString {
        append("{")
        if (req.systemPrompt.isNotBlank()) {
            append("\"systemInstruction\":{\"parts\":[{\"text\":")
            append(jsonString(req.systemPrompt))
            append("}]},")
        }
        if (req.toolDefinitions.isNotEmpty()) {
            append("\"tools\":[{\"functionDeclarations\":[")
            req.toolDefinitions.forEachIndexed { index, definition ->
                if (index > 0) append(",")
                append(ToolDefinitionJson.geminiDeclaration(definition))
            }
            append("]}],")
            append(ToolChoiceJson.geminiMember(req.toolChoice, hasTools = true, toolName = req.toolChoiceName))
        }
        // Build provider turns first so adjacent plain-text turns can be merged and a
        // parallel batch of tool results can be sent as ONE user turn, which is what Gemini
        // requires (FC1, FC2, FR1, FR2 — interleaving them is a 400).
        val signaturesRequired = modelRequiresThoughtSignatures(model)
        val turns = mutableListOf<GeminiTurn>()
        val history = req.conversationHistory
        var index = 0
        while (index < history.size) {
            val turn = history[index]
            if (turn.kind == "tool_result") {
                val responseParts = mutableListOf<String>()
                while (index < history.size && history[index].kind == "tool_result") {
                    val result = history[index]
                    responseParts += buildString {
                        append("{\"functionResponse\":{\"name\":")
                        append(jsonString(result.toolName))
                        append(",\"response\":{\"result\":")
                        append(jsonString(result.content))
                        append("}}}")
                    }
                    index++
                }
                turns += GeminiTurn("user", responseParts, mergeable = false)
                continue
            }
            val calls = if (turn.role == "assistant") ToolCallHistoryCodec.parseMarkers(turn.content) else emptyList()
            if (calls.isNotEmpty()) {
                val callParts = calls.mapIndexed { callIndex, call ->
                    // Gemini 3+ rejects (HTTP 400) a request whose current-turn function call
                    // lacks its thought signature. Echo the real one; only when it is absent
                    // (old history, injected calls) use Google's documented bypass value, and
                    // only on the first call of a step, which is the one that is validated.
                    val signature = call.thoughtSignature.ifBlank {
                        if (signaturesRequired && callIndex == 0) SKIP_SIGNATURE_VALIDATOR else ""
                    }
                    buildString {
                        append("{\"functionCall\":{\"name\":")
                        append(jsonString(call.name))
                        append(",\"args\":").append(call.arguments.toString())
                        append("}")
                        if (signature.isNotBlank()) append(",\"thoughtSignature\":").append(jsonString(signature))
                        append("}")
                    }
                }.toMutableList()
                turns += GeminiTurn("model", callParts, mergeable = false)
                index++
                continue
            }
            index++
            // An empty text part is a request error on Gemini; a blank turn carries nothing.
            if (turn.content.isBlank()) continue
            val role = if (turn.role == "assistant") "model" else "user"
            val textPart = "{\"text\":${jsonString(turn.content)}}"
            val last = turns.lastOrNull()
            if (last != null && last.mergeable && last.role == role) last.parts += textPart
            else turns += GeminiTurn(role, mutableListOf(textPart), mergeable = true)
        }
        if (req.prompt.isNotBlank() || req.imageParts.isNotEmpty() || req.inlineDataParts.isNotEmpty()) {
            val promptParts = mutableListOf<String>()
            if (req.prompt.isNotBlank()) promptParts += "{\"text\":${jsonString(req.prompt)}}"
            req.imageParts.forEach { image ->
                // Gemini REST expects snake_case inline_data parts. An OpenAI
                // image_url object is not valid Gemini request JSON.
                promptParts += buildString {
                    append("{\"inline_data\":{\"mime_type\":")
                    append(jsonString(image.mimeType.ifBlank { "image/jpeg" }))
                    append(",\"data\":")
                    append(jsonString(image.base64Data))
                    append("}}")
                }
            }
            req.inlineDataParts.forEach { part ->
                promptParts += buildString {
                    append("{\"inline_data\":{\"mime_type\":")
                    append(jsonString(part.mimeType))
                    append(",\"data\":")
                    append(jsonString(part.base64Data))
                    append("}}")
                }
            }
            val last = turns.lastOrNull()
            if (last != null && last.mergeable && last.role == "user") last.parts += promptParts
            else turns += GeminiTurn("user", promptParts, mergeable = true)
        }
        append("\"contents\":[")
        turns.forEachIndexed { turnIndex, turn ->
            if (turnIndex > 0) append(",")
            append("{\"role\":\"${turn.role}\",\"parts\":[")
            append(turn.parts.joinToString(","))
            append("]}")
        }
        append("],")
        // `maxOutputTokens` on thinking models (Gemini 2.5/3) is shared with the model's hidden
        // reasoning. A 384/2048 cap sized for visible text is exhausted by thinking and the answer
        // stops mid-word (finishReason MAX_TOKENS). Use a floor; brevity is requested in the prompt.
        val outputBudget = CloudRequestBudget.geminiOutputBudget(req.maxTokens)
        append("\"generationConfig\":{\"maxOutputTokens\":$outputBudget,\"temperature\":${req.temperature}")
        // JSON-mode/responseSchema together with function declarations is rejected by Gemini
        // (HTTP 400). When tools are present the UI document travels through the render_ui
        // tool call or the fenced airi-ui block instead of provider structured output.
        if (req.toolDefinitions.isEmpty()) {
            req.structuredOutput?.let { spec ->
                append(",")
                append(StructuredOutputJson.gemini(spec))
            }
        }
        append("}")
        append("}")
    }

    private class GeminiTurn(val role: String, val parts: MutableList<String>, val mergeable: Boolean)

    private fun jsonString(s: String): String = buildString {
        append('"')
        for (c in s) when (c) {
            '"'      -> append("\\\"")
            '\\'     -> append("\\\\")
            '\n'     -> append("\\n")
            '\r'     -> append("\\r")
            '\t'     -> append("\\t")
            '\b'     -> append("\\b")
            '\u000C' -> append("\\f")
            else     -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }

    companion object {
        private const val TAG              = "AIRI_GeminiAdapter"
        private const val BASE_URL         = "https://generativelanguage.googleapis.com/v1beta"
        /** Stable Google model ID; aliases are intentionally not used in production. */
        const val DEFAULT_MODEL            = "gemini-3.5-flash-lite"

        /** Documented bypass value for function calls that carry no provider signature. */
        private const val SKIP_SIGNATURE_VALIDATOR = "skip_thought_signature_validator"

        /**
         * Gemini 3+ validates thought signatures on function calls. Unknown names are treated as
         * modern; only an explicit 1.x/2.x id is exempt.
         */
        internal fun modelRequiresThoughtSignatures(model: String): Boolean {
            val id = model.lowercase().removePrefix("models/")
            val major = Regex("gemini-(\\d+)").find(id)?.groupValues?.get(1)?.toIntOrNull() ?: return true
            return major >= 3
        }
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS    = 90_000
        private const val TOOL_READ_TIMEOUT_MS = 300_000
    }
}
