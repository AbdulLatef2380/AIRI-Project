package com.airi.assistant.execution.cloud

import android.util.Log
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.AttachmentDeliveryStage
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.CompletionMetadata
import com.airi.assistant.execution.security.SecureApiKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import org.json.JSONObject

/**
 * Production-grade Anthropic Claude streaming adapter.
 *
 * ## Wire protocol
 * Uses the Anthropic Messages API with SSE streaming:
 *   POST https://api.anthropic.com/v1/messages
 *   anthropic-version: 2026-10-21
 *   x-api-key: {API_KEY}
 *   Content-Type: application/json
 *
 * ## SSE event types (Anthropic-specific, NOT OpenAI-compatible)
 *  - `content_block_delta` with `delta.text` — incremental token
 *  - `message_delta` with `usage.output_tokens` — completion count
 *  - `message_start` with `message.usage.input_tokens` — prompt count
 *  - `message_stop` — stream end sentinel
 *
 * ## Token usage
 * Prompt tokens from `message_start.message.usage.input_tokens`.
 * Completion tokens from `message_delta.usage.output_tokens`.
 *
 * ## Cancellation + error handling
 * Same pattern as [GeminiAdapter]: finally block disconnects, ensureActive()
 * checked per token, [CloudErrorMapper] for normalized error types.
 */
class AnthropicAdapter(
    private val keyStore: SecureApiKeyStore,
    private val model:    String = DEFAULT_MODEL,
    private val transport: CloudHttpTransport = DefaultCloudHttpTransport
) : CloudProviderAdapter {

    override val providerId: String = "anthropic"
    override val structuredOutputTransport: StructuredOutputTransport = StructuredOutputTransport.JSON_SCHEMA

    override val isAvailable: Boolean
        get() = keyStore.hasKey(CloudProvider.ANTHROPIC)

    override suspend fun streamGenerate(
        request:  ExecutionRequest,
        onToken:  suspend (String) -> Unit,
        onUsage:  suspend (Int, Int) -> Unit
    ): CloudProviderAdapter.AdapterResult = withContext(Dispatchers.IO) {

        request.attachmentTrace?.setProvider(CloudProvider.ANTHROPIC)
        val apiKey = keyStore.getKey(CloudProvider.ANTHROPIC)
            ?: return@withContext CloudProviderAdapter.AdapterResult.Failure(
                error     = "No Anthropic API key configured",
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

        val body    = AnthropicPayloadContract.buildRequestBody(request, model)
        val attachmentIds = AnthropicPayloadContract.attachmentIds(request)
        val trace = request.attachmentTrace
        val hasNativeParts = request.imageParts.isNotEmpty() || request.inlineDataParts.isNotEmpty()
        if (hasNativeParts) {
            if (!AnthropicPayloadContract.containsNonEmptyContent(request)) {
                trace?.reject("Anthropic attachment payload contained unsupported or empty content.")
                return@withContext CloudProviderAdapter.AdapterResult.Failure(
                    error = "Anthropic attachment payload is empty or unsupported",
                    errorType = CloudErrorType.INVALID_REQUEST,
                    retryable = false,
                )
            }
            trace?.mark(AttachmentDeliveryStage.PROVIDER_PAYLOAD_BUILT, attachmentIds)
            request.imageParts.forEach { trace?.markPayloadContainsContent(it.attachmentId, it.base64Data.length.toLong()) }
            request.inlineDataParts.forEach { trace?.markPayloadContainsContent(it.attachmentId, it.base64Data.length.toLong()) }
        }
        var conn: HttpURLConnection? = null
        var connWatcher: kotlinx.coroutines.Job? = null
        val fullText       = StringBuilder()
        val nativeCalls    = linkedMapOf<String, NativeToolCallWire.Call>()
        // content block index -> tool call id, so input_json_delta goes to its own block.
        val callIdByBlock  = mutableMapOf<Int, String>()
        var promptTokens   = 0
        var completeTokens = 0
        val startMs        = System.currentTimeMillis()

        try {
            conn = transport.open(ENDPOINT).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout    = READ_TIMEOUT_MS
                doOutput       = true
                setRequestProperty("Content-Type",      "application/json")
                setRequestProperty("Accept",             "text/event-stream")
                setRequestProperty("x-api-key",          apiKey)
                setRequestProperty("anthropic-version",  ANTHROPIC_VERSION)
            }
            connWatcher = watchConnectionForCancellation(requireNotNull(conn))

            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            trace?.mark(AttachmentDeliveryStage.HTTP_REQUEST_DISPATCHED, attachmentIds)

            val httpCode = conn.responseCode
            if (httpCode !in 200..299) {
                trace?.markProviderResponse(false, attachmentIds)
                val errBody = conn.errorStream?.bufferedReader()?.readText() ?: "HTTP $httpCode"
                val mapped  = CloudErrorMapper.map(httpCode, errBody, retryAfterHeader = conn.getHeaderField("Retry-After"))
                Log.w(TAG, "CLOUD_HTTP_FAILURE provider=anthropic code=$httpCode errorType=${mapped.type}")
                return@withContext CloudProviderAdapter.AdapterResult.Failure(
                    error     = mapped.message,
                    errorType = mapped.type,
                    retryable = mapped.retryable,
                    httpCode  = httpCode,
                    retryAfterMs = mapped.retryAfterMs
                )
            }

            var currentEventType = ""
            var sawMessageStop = false
            var stopReason: String? = null

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line: String?
                // Label the loop so inner `when` branches can `continue` it without
                // accidentally exiting the enclosing `use` lambda.
                sseLoop@ while (reader.readLine().also { line = it } != null) {
                    ensureActive()
                    val raw = line!!.trim()

                    when {
                        raw.startsWith("event:") -> {
                            currentEventType = raw.removePrefix("event:").trim()
                        }
                        raw.startsWith("data:") -> {
                            val payload = raw.removePrefix("data:").trim()
                            // Blank data lines are normal SSE field separators — skip them.
                            if (payload.isBlank()) continue@sseLoop

                            when (currentEventType) {
                                "content_block_start" -> {
                                    val block = runCatching { JSONObject(payload).optJSONObject("content_block") }.getOrNull()
                                    if (block?.optString("type") == "tool_use") {
                                        val id = block.optString("id", block.optString("name"))
                                        runCatching { JSONObject(payload).optInt("index", -1) }.getOrDefault(-1)
                                            .takeIf { it >= 0 }?.let { callIdByBlock[it] = id }
                                        nativeCalls[id] = NativeToolCallWire.Call(
                                            name = block.optString("name"),
                                            argumentsJson = block.optJSONObject("input")?.toString() ?: "{}",
                                            id = id,
                                        )
                                    }
                                }
                                "content_block_delta" -> {
                                    val delta = runCatching { JSONObject(payload).optJSONObject("delta") }.getOrNull()
                                    if (delta?.optString("type") == "input_json_delta") {
                                        val blockIndex = runCatching { JSONObject(payload).optInt("index", -1) }.getOrDefault(-1)
                                        val id = callIdByBlock[blockIndex] ?: nativeCalls.keys.lastOrNull()
                                        val current = id?.let(nativeCalls::get)
                                        if (id != null && current != null) {
                                            nativeCalls[id] = current.copy(
                                                argumentsJson = if (current.argumentsJson == "{}") {
                                                    delta.optString("partial_json", "")
                                                } else current.argumentsJson + delta.optString("partial_json", "")
                                            )
                                            nativeCalls[id]?.let { request.onToolDraft?.invoke(it.name, it.argumentsJson) }
                                        }
                                    } else {
                                        val token = extractDeltaText(payload)
                                        if (token.isNotEmpty()) {
                                            fullText.append(token)
                                            onToken(token)
                                        }
                                    }
                                }
                                "message_start" -> {
                                    promptTokens = extractIntField(payload, "input_tokens") ?: 0
                                }
                                "message_delta" -> {
                                    completeTokens = extractIntField(payload, "output_tokens") ?: completeTokens
                                    stopReason = runCatching {
                                        JSONObject(payload).optJSONObject("delta")?.optString("stop_reason")
                                    }.getOrNull()?.takeIf { it.isNotBlank() }
                                }
                                // message_stop signals end of stream — exit the use block cleanly.
                                "message_stop" -> {
                                    sawMessageStop = true
                                    return@use
                                }
                            }
                        }
                    }
                }
            }

            if (!sawMessageStop) {
                trace?.markProviderResponse(false, attachmentIds)
                return@withContext CloudProviderAdapter.AdapterResult.Failure(
                    error = "Anthropic stream ended before message_stop",
                    errorType = CloudErrorType.CONNECTION_LOST,
                    retryable = fullText.isEmpty(),
                    httpCode = -2,
                )
            }

            if (nativeCalls.isNotEmpty()) {
                val wire = NativeToolCallWire.encode(nativeCalls.values.toList())
                onToken(wire)
                trace?.mark(AttachmentDeliveryStage.PROVIDER_RESPONSE_RECEIVED, attachmentIds)
                trace?.markProviderResponse(true, attachmentIds)
                onUsage(promptTokens, completeTokens)
                return@withContext CloudProviderAdapter.AdapterResult.Success(
                    fullText = wire,
                    latencyMs = System.currentTimeMillis() - startMs,
                    promptTokens = promptTokens,
                    completionTokens = completeTokens,
                    executedModelId = model,
                    completion = CompletionMetadata.fromProvider(providerId, stopReason ?: "message_stop"),
                )
            }
            val latency = System.currentTimeMillis() - startMs
            if (fullText.isBlank()) {
                trace?.markProviderResponse(false, attachmentIds)
                return@withContext CloudProviderAdapter.AdapterResult.Failure(
                    error = "Provider returned no text",
                    errorType = CloudErrorType.UNKNOWN,
                    retryable = false,
                    httpCode = 200
                )
            }
            trace?.mark(AttachmentDeliveryStage.PROVIDER_RESPONSE_RECEIVED, attachmentIds)
            trace?.markProviderResponse(true, attachmentIds)
            onUsage(promptTokens, completeTokens)
            Log.i(TAG, "Complete: ${fullText.length} chars ${promptTokens}p+${completeTokens}c ${latency}ms")

            CloudProviderAdapter.AdapterResult.Success(
                fullText         = fullText.toString(),
                latencyMs        = latency,
                promptTokens     = promptTokens,
                completionTokens = completeTokens,
                executedModelId  = model,
                completion       = CompletionMetadata.fromProvider(providerId, stopReason ?: "message_stop")
            )

        } catch (e: kotlinx.coroutines.CancellationException) {
            Log.i(TAG, "Cancelled after ${fullText.length} chars")
            throw e
        } catch (e: java.net.SocketTimeoutException) {
            // A watcher-triggered disconnect surfaces here; report cancellation, not a provider error.
            currentCoroutineContext().ensureActive()
            trace?.markProviderResponse(false, attachmentIds)
            val mapped = CloudErrorMapper.map(-1, e.message ?: "timeout")
            CloudProviderAdapter.AdapterResult.Failure(
                error = mapped.message, errorType = mapped.type,
                retryable = mapped.retryable, httpCode = -1
            )
        } catch (e: java.io.IOException) {
            // A watcher-triggered disconnect surfaces here; report cancellation, not a provider error.
            currentCoroutineContext().ensureActive()
            trace?.markProviderResponse(false, attachmentIds)
            val code = if (fullText.isNotEmpty()) -2 else -1
            val mapped = CloudErrorMapper.map(code, e.message ?: "io error")
            Log.w(TAG, "IOException code=$code: ${e.message}")
            CloudProviderAdapter.AdapterResult.Failure(
                error = mapped.message, errorType = mapped.type,
                retryable = mapped.retryable, httpCode = code
            )
        } finally {
            connWatcher?.cancel()
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    // ── Request builder ───────────────────────────────────────────────────────

    private fun buildRequestBody(req: ExecutionRequest): String = buildString {
        append("{")
        append("\"model\":${jsonString(model)},")
        append("\"max_tokens\":${req.maxTokens},")

        if (req.systemPrompt.isNotBlank()) {
            append("\"system\":${jsonString(req.systemPrompt)},")
        }

        append("\"messages\":[")
        var needsComma = false
        for (turn in req.conversationHistory) {
            if (needsComma) append(",")
            append("{\"role\":\"${turn.role}\",\"content\":${jsonString(turn.content)}}")
            needsComma = true
        }
        if (req.prompt.isNotBlank()) {
            if (needsComma) append(",")
            append("{\"role\":\"user\",\"content\":${jsonString(req.prompt)}}")
        }
        append("],")
        append("\"stream\":true")
        append("}")
    }

    // ── Anthropic SSE parsers ─────────────────────────────────────────────────

    private fun extractDeltaText(json: String): String {
        val deltaIdx = json.indexOf("\"delta\"")
        val fromIdx  = if (deltaIdx >= 0) deltaIdx else 0
        val textIdx  = json.indexOf("\"text\"", fromIdx)
        if (textIdx < 0) return ""
        val colonIdx = json.indexOf(":", textIdx)
        if (colonIdx < 0) return ""
        val afterColon = json.substring(colonIdx + 1).trimStart()
        if (!afterColon.startsWith("\"")) return ""
        val e = findStringEnd(afterColon, 1)
        if (e < 0) return ""
        return afterColon.substring(1, e)
            .replace("\\n", "\n").replace("\\\"", "\"")
            .replace("\\\\", "\\").replace("\\t", "\t")
    }

    private fun extractIntField(json: String, field: String): Int? {
        val idx = json.indexOf("\"$field\"")
        if (idx < 0) return null
        val colonIdx = json.indexOf(":", idx)
        if (colonIdx < 0) return null
        val after = json.substring(colonIdx + 1).trimStart()
        return after.takeWhile { it.isDigit() }.toIntOrNull()
    }

    private fun findStringEnd(s: String, start: Int): Int {
        var i = start
        while (i < s.length) {
            when { s[i] == '\\' -> i += 2; s[i] == '"' -> return i; else -> i++ }
        }
        return -1
    }

    private fun jsonString(s: String): String =
        "\"${s.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\t","\\t")}\""

    companion object {
        private const val TAG               = "AIRI_AnthropicAdapter"
        private const val ENDPOINT          = "https://api.anthropic.com/v1/messages"
        private const val ANTHROPIC_VERSION = "2026-10-21"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS    = 90_000
        const val DEFAULT_MODEL             = "claude-haiku-4-5"
    }
}
