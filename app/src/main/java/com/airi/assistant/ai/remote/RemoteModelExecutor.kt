package com.airi.assistant.ai.remote

import android.util.Log
import com.airi.assistant.execution.cloud.LocalEndpointPolicy
import com.airi.assistant.execution.cloud.watchConnectionForCancellation
import com.airi.assistant.domain.logging.LoggingService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Legacy remote model executor for RemoteModelRegistry custom-server paths.
 *
 * Production-hardened over the original implementation:
 *  - [cancelCurrentRequest] disconnects the active [HttpURLConnection] from
 *    any thread, immediately unblocking the blocked IO read.
 *  - Coroutine cancellation (timeout or caller cancel) disconnects the socket through
 *    [watchConnectionForCancellation], which unblocks a blocked read immediately. A blocked
 *    `readLine()` ignores coroutine cancellation on its own, so this watcher is required.
 *  - [ensureActive] is also checked in the stream loop once a line has been read.
 *  - Connection stored in [@Volatile] field so [cancelCurrentRequest] sees
 *    the current connection without synchronization overhead.
 *  - Proper `finally { conn.disconnect() }` on every code path.
 *  - MAX_RETRIES increased to 2 with [RETRY_DELAY_MS] between attempts.
 *
 * This class is kept for backward compatibility with [RemoteModelRegistry]
 * custom-endpoint paths. New providers use [CloudAdapterFactory] instead.
 */
class RemoteModelExecutor {

    companion object {
        private const val TAG              = "RemoteModelExecutor"
        private const val TIMEOUT_MS       = 90_000L
        private const val CONNECT_TIMEOUT  = 8_000
        private const val READ_TIMEOUT     = 90_000
        private const val MAX_RETRIES      = 2
        private const val RETRY_DELAY_MS   = 1_500L
        private const val ERROR_BODY_LIMIT = 200
        /** Audit 2.5: a custom server must not be able to flood memory with a non-streaming reply. */
        private const val MAX_RESPONSE_CHARS = 4_000_000

        /** Streaming: max wait for the first byte of the SSE body (reasoning models can be slow). */
        internal const val FIRST_BYTE_TIMEOUT_MS = 90_000L
        /** Streaming: max silence between two received lines once the stream has started. */
        internal const val IDLE_TIMEOUT_MS = 60_000L

        /**
         * Only transient failures that happened before any token was delivered are retried:
         * network errors, HTTP 429 and 5xx. Timeouts, 4xx and policy rejections are final.
         */
        fun shouldRetryStream(error: String, tokensDelivered: Boolean): Boolean {
            if (tokensDelivered) return false
            val e = error.lowercase()
            if (e.contains("timed out after") || e.contains("rejected by local security")) return false
            val http = Regex("""^http (\d{3})""").find(e)?.groupValues?.get(1)?.toIntOrNull()
            if (http != null) return http == 429 || http in 500..599
            return true
        }
    }

    /**
     * In-flight connections (audit 4.3). A single shared field let a second concurrent request
     * overwrite the first one's reference and let its `finally` erase the other's; each request
     * now registers and removes only its own connection.
     */
    private val activeConnections: MutableSet<HttpURLConnection> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<HttpURLConnection, Boolean>())

    /**
     * Cancel the in-flight request immediately by disconnecting the socket.
     * Thread-safe. No-op if no request is in flight.
     */
    fun cancelCurrentRequest() {
        for (conn in activeConnections.toList()) {
            Log.i(TAG, "cancelCurrentRequest: disconnecting active connection")
            try { conn.disconnect() } catch (e: Exception) {
                Log.w(TAG, "cancelCurrentRequest: disconnect failed: ${e.message}")
            }
        }
    }

    sealed class RemoteResult {
        data class Success(val text: String, val latencyMs: Long) : RemoteResult()
        data class Failure(val error: String)                      : RemoteResult()
    }

    suspend fun generate(
        model: RemoteModel,
        prompt: String,
        systemPrompt: String = "",
        maxTokens: Int = 512,
        temperature: Float = 0.8f
    ): RemoteResult = withContext(Dispatchers.IO) {
        if (!LocalEndpointPolicy.isAllowed(model.serverUrl)) {
            return@withContext RemoteResult.Failure("Endpoint rejected by local security policy")
        }
        val startMs = System.currentTimeMillis()
        var lastError = "Unknown error"
        for (attempt in 0..MAX_RETRIES) {
            ensureActive()
            val result = withTimeoutOrNull(TIMEOUT_MS) {
                runCatching {
                    executeRequest(model, prompt, systemPrompt, maxTokens, temperature)
                }.getOrElse { e ->
                    if (e is CancellationException) throw e
                    currentCoroutineContext().ensureActive()
                    lastError = e.javaClass.simpleName
                    null
                }
            }
            if (result != null) {
                val latency = System.currentTimeMillis() - startMs
                LoggingService.debug(TAG, "Remote response in ${latency}ms (attempt ${attempt + 1})")
                return@withContext RemoteResult.Success(result, latency)
            }
            if (attempt < MAX_RETRIES) {
                Log.w(TAG, "Remote attempt ${attempt + 1} failed type=$lastError; retrying in ${RETRY_DELAY_MS}ms")
                delay(RETRY_DELAY_MS)
            }
        }
        LoggingService.error(TAG, "Remote model failed after $MAX_RETRIES retries type=$lastError")
        RemoteResult.Failure("Remote request failed")
    }

    suspend fun generateStream(
        model: RemoteModel,
        prompt: String,
        systemPrompt: String = "",
        maxTokens: Int = 512,
        temperature: Float = 0.8f,
        onToken: suspend (String) -> Unit
    ): RemoteResult = withContext(Dispatchers.IO) {
        if (!LocalEndpointPolicy.isAllowed(model.serverUrl)) {
            return@withContext RemoteResult.Failure("Endpoint rejected by local security policy")
        }
        val startMs = System.currentTimeMillis()
        var result: RemoteResult = RemoteResult.Failure("Remote streaming failed")
        // Report 1, item 14 (stage 27): retry the stream like generate() does, but only
        // while nothing has reached the caller. After the first token a retry would
        // duplicate text, so a mid-stream failure is returned as-is.
        for (attempt in 0..MAX_RETRIES) {
            ensureActive()
            var tokensDelivered = false
            // Audit 4.2: no total deadline. A reply that keeps streaming must never be cut;
            // only a stalled connection (no first byte / no data for a while) is aborted.
            result = runCatching {
                executeStreamingRequest(model, prompt, systemPrompt, maxTokens, temperature) { token ->
                    tokensDelivered = true
                    onToken(token)
                }
            }.getOrElse { e ->
                if (e is CancellationException) throw e
                currentCoroutineContext().ensureActive()
                RemoteResult.Failure(e.message ?: "Remote streaming failed")
            }
            val failure = result as? RemoteResult.Failure ?: break
            if (!shouldRetryStream(failure.error, tokensDelivered) || attempt >= MAX_RETRIES) break
            Log.w(TAG, "Remote stream attempt ${attempt + 1} failed before first token; retrying in ${RETRY_DELAY_MS}ms")
            delay(RETRY_DELAY_MS)
        }
        if (result is RemoteResult.Success) {
            LoggingService.debug(TAG, "Remote stream completed in ${System.currentTimeMillis() - startMs}ms")
        }
        return@withContext result
    }


    suspend fun testConnection(model: RemoteModel, timeoutMs: Long = 10_000L): Boolean = withContext(Dispatchers.IO) {
        if (!LocalEndpointPolicy.isAllowed(model.serverUrl)) return@withContext false
        val socketTimeoutMs = timeoutMs.coerceIn(1L, 8_000L).toInt()
        withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
            runCatching {
                val url  = URL(normalizeUrl(model.serverUrl) + "/v1/models")
                val conn = url.openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = socketTimeoutMs
                    conn.readTimeout    = socketTimeoutMs
                    conn.requestMethod  = "GET"
                    if (model.apiKey.isNotBlank()) {
                        conn.setRequestProperty("Authorization", "Bearer ${model.apiKey}")
                    }
                    conn.connect()
                    val code = conn.responseCode
                    code in 200..299
                } finally {
                    conn.disconnect()
                }
            }.getOrElse { false }
        } ?: false
    }

    private suspend fun executeRequest(
        model: RemoteModel,
        prompt: String,
        systemPrompt: String,
        maxTokens: Int,
        temperature: Float
    ): String {
        val conn = (URL("${normalizeUrl(model.serverUrl)}/v1/chat/completions")
            .openConnection() as HttpURLConnection)
        activeConnections.add(conn)
        val watcher = watchConnectionForCancellation(conn)
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT
            conn.readTimeout    = READ_TIMEOUT
            conn.doOutput       = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (model.apiKey.isNotBlank()) {
                conn.setRequestProperty("Authorization", "Bearer ${model.apiKey}")
            }

            val body = RemoteJson.buildChatRequest(model.name, systemPrompt, prompt, maxTokens, temperature, stream = false)
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                throw RuntimeException(httpErrorMessage(code, conn))
            }

            return parseCompletionText(readBounded(conn.inputStream, MAX_RESPONSE_CHARS))
        } finally {
            watcher.cancel()
            activeConnections.remove(conn)
            conn.disconnect()
        }
    }

    private suspend fun executeStreamingRequest(
        model: RemoteModel,
        prompt: String,
        systemPrompt: String,
        maxTokens: Int,
        temperature: Float,
        onToken: suspend (String) -> Unit
    ): RemoteResult {
        val startMs  = System.currentTimeMillis()
        val conn     = (URL("${normalizeUrl(model.serverUrl)}/v1/chat/completions")
            .openConnection() as HttpURLConnection)
        activeConnections.add(conn)
        val watcher = watchConnectionForCancellation(conn)
        val fullResponse = StringBuilder()
        val lastActivityMs = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        val streamStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        val stalled = java.util.concurrent.atomic.AtomicBoolean(false)
        val stallWatchdog = kotlinx.coroutines.CoroutineScope(currentCoroutineContext()).launch {
            while (true) {
                delay(1_000L)
                val limit = if (streamStarted.get()) IDLE_TIMEOUT_MS else FIRST_BYTE_TIMEOUT_MS
                if (System.currentTimeMillis() - lastActivityMs.get() > limit) {
                    stalled.set(true)
                    try { conn.disconnect() } catch (_: Exception) {}
                    break
                }
            }
        }
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT
            conn.readTimeout    = READ_TIMEOUT
            conn.doOutput       = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "text/event-stream")
            if (model.apiKey.isNotBlank()) {
                conn.setRequestProperty("Authorization", "Bearer ${model.apiKey}")
            }

            val body = RemoteJson.buildChatRequest(model.name, systemPrompt, prompt, maxTokens, temperature, stream = true)
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code !in 200..299) {
                throw RuntimeException(httpErrorMessage(code, conn))
            }

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val raw = reader.readLine() ?: break
                    lastActivityMs.set(System.currentTimeMillis())
                    streamStarted.set(true)
                    currentCoroutineContext().ensureActive()
                    val line = raw.trim()
                    if (!line.startsWith("data:")) continue
                    val payload = line.removePrefix("data:").trim()
                    if (payload == "[DONE]") break
                    val token = parseDeltaText(payload)
                    if (token.isNotEmpty()) {
                        fullResponse.append(token)
                        onToken(token)
                    }
                }
            }
            // A watchdog disconnect can surface as a clean EOF; never report that as success.
            if (stalled.get()) throw java.io.IOException("stream stalled")
            return RemoteResult.Success(fullResponse.toString(), System.currentTimeMillis() - startMs)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (stalled.get()) {
                val secs = (if (streamStarted.get()) IDLE_TIMEOUT_MS else FIRST_BYTE_TIMEOUT_MS) / 1000
                // Message keeps "timed out after" so shouldRetryStream() treats it as final.
                return RemoteResult.Failure("Remote model timed out after ${secs}s without data")
            }
            throw e
        } finally {
            stallWatchdog.cancel()
            watcher.cancel()
            activeConnections.remove(conn)
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }

    private fun readBounded(stream: java.io.InputStream, maxChars: Int): String {
        val out = StringBuilder()
        stream.bufferedReader(Charsets.UTF_8).use { r ->
            val buf = CharArray(8 * 1024)
            while (true) {
                val n = r.read(buf)
                if (n < 0) break
                if (out.length + n > maxChars) throw java.io.IOException("Response too large")
                out.append(buf, 0, n)
            }
        }
        return out.toString()
    }

    /** "HTTP <code>: <body>" with the body capped so provider error bodies cannot flood logs/UI. */
    private fun httpErrorMessage(code: Int, conn: HttpURLConnection): String {
        val body = runCatching {
            conn.errorStream?.bufferedReader()?.use { r ->
                val buf = CharArray(ERROR_BODY_LIMIT)
                val n = r.read(buf)
                if (n > 0) String(buf, 0, n) else ""
            }
        }.getOrNull().orEmpty().trim()
        return if (body.isEmpty()) "HTTP $code" else "HTTP $code: $body"
    }

    // ── JSON (spec-compliant, see RemoteJson) ─────────────────────────────────

    private fun parseCompletionText(json: String): String = RemoteJson.parseCompletionText(json)

    private fun parseDeltaText(json: String): String = RemoteJson.parseDeltaText(json)

    /**
     * Normalise a server URL for use as a base path.
     *
     * Strips trailing slash. If the URL already ends with "/v1", that suffix
     * is removed because every call site appends "/v1/chat/completions" or
     * "/v1/models" — we must never produce "…/v1/v1/…".
     *
     * Examples:
     *  "https://api.groq.com/openai/v1"  → "https://api.groq.com/openai"
     *  "http://localhost:11434/v1"        → "http://localhost:11434"
     *  "http://localhost:11434"           → "http://localhost:11434"
     *  "https://openrouter.ai/api"        → "https://openrouter.ai/api"
     */
    private fun normalizeUrl(url: String): String {
        val trimmed = url.trimEnd('/')
        return if (trimmed.endsWith("/v1")) trimmed.dropLast(3).trimEnd('/') else trimmed
    }
}
