package com.airi.assistant.connector.mcp.remote

/** Raw answer. [body] may contain tokens or private content: never log it. */
class McpHttpResponse(val status: Int, val headers: Map<String, String>, val body: String) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    override fun toString(): String = "McpHttpResponse(status=$status, body=<redacted>)"
}

/**
 * HTTP seam for the remote MCP client. Implementations must not follow redirects (requests carry
 * bearer tokens) and must not log URLs, headers or bodies. I/O failures are thrown as
 * [java.io.IOException].
 *
 * For `text/event-stream` answers the implementation returns the JSON of the first event accepted by
 * [isFinalEvent] as the body, without waiting for the stream to close.
 */
fun interface McpHttp {
    suspend fun exchange(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        isFinalEvent: (String) -> Boolean,
    ): McpHttpResponse
}

/** Reads server-sent events line by line and stops at the first event accepted by [isFinal]. */
internal fun firstSseEvent(nextLine: () -> String?, isFinal: (String) -> Boolean, maxChars: Int = MAX_MCP_BODY_CHARS): String {
    val data = StringBuilder()
    var total = 0
    while (true) {
        val line = nextLine()
        if (line == null || line.isEmpty()) {
            if (data.isNotEmpty()) {
                val event = data.toString()
                if (isFinal(event)) return event
                data.setLength(0)
            }
            if (line == null) return ""
            continue
        }
        total += line.length
        if (total > maxChars) throw java.io.IOException("MCP event stream too large")
        if (line.startsWith("data:")) {
            if (data.isNotEmpty()) data.append('\n')
            data.append(line.removePrefix("data:").removePrefix(" "))
        }
    }
}

internal const val MAX_MCP_BODY_CHARS = 2_000_000
