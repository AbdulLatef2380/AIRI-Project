package com.airi.assistant.connector.mcp.remote

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** [status] is the HTTP status, or 200 when the server answered with a JSON-RPC error. */
class McpProtocolException(val status: Int, message: String) : IOException(message)

/**
 * Minimal Streamable HTTP client for both protocol eras: the stateless 2026-07-28 revision (probed
 * with server/discover) and the initialize-based revisions older servers still speak.
 */
class McpProtocolClient(
    private val http: McpHttp,
    private val serverUrl: String,
    private val clientVersion: String,
) {
    private data class Session(val id: String?, val protocolVersion: String, val token: String, val modern: Boolean = false)

    @Volatile private var session: Session? = null
    private val ids = AtomicLong(0)
    /** Tool name to the arguments the server wants mirrored into Mcp-Param-* headers. */
    private val paramHeaders = java.util.concurrent.ConcurrentHashMap<String, List<McpParamHeader>>()

    fun reset() { session = null }

    /** Every tool the server offers, following pagination. */
    suspend fun listTools(token: String): JSONArray {
        val all = JSONArray()
        var cursor: String? = null
        repeat(MAX_PAGES) {
            val params = JSONObject().apply { cursor?.let { put("cursor", it) } }
            val result = request(token, "tools/list", params)
            val page = result.optJSONArray("tools") ?: JSONArray()
            for (i in 0 until page.length()) {
                val tool = page.getJSONObject(i)
                // Invalid x-mcp-header annotations exclude only the tool that carries them.
                val mirrored = McpParamHeader.parse(tool.optJSONObject("inputSchema"))
                if (session?.modern == true) {
                    if (mirrored == null) continue
                    paramHeaders[tool.optString("name")] = mirrored
                }
                all.put(tool)
            }
            cursor = result.optString("nextCursor").takeIf { it.isNotEmpty() && !result.isNull("nextCursor") }
                ?: return all
        }
        return all
    }

    suspend fun callTool(token: String, name: String, arguments: JSONObject): JSONObject =
        request(token, "tools/call", JSONObject().put("name", name).put("arguments", arguments))

    private suspend fun request(token: String, method: String, params: JSONObject): JSONObject {
        val active = session?.takeIf { it.token == token } ?: open(token)
        return try {
            rpc(token, active, method, params).first
        } catch (e: McpProtocolException) {
            // 404 with a session id means the session expired and the request was not executed.
            if (e.status != 404 || active.id == null) throw e
            session = null
            rpc(token, open(token), method, params).first
        }
    }

    private suspend fun open(token: String): Session = discover(token) ?: initialize(token)

    /**
     * Returns a stateless session when the server speaks [MODERN_VERSION], or null to fall back to
     * initialize. Auth, rate-limit and server errors are thrown: they say nothing about the era.
     */
    private suspend fun discover(token: String): Session? {
        val candidate = Session(null, MODERN_VERSION, token, modern = true)
        val id = ids.incrementAndGet()
        val params = withMeta(JSONObject())
        val payload = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "server/discover").put("params", params)
        val response = http.exchange(
            "POST", serverUrl, headers(token, candidate, "server/discover", params), payload.toString(),
        ) { isAnswer(it, id) }
        if (response.status !in 200..299 && response.status !in LEGACY_STATUSES) {
            throw McpProtocolException(response.status, "MCP server returned HTTP ${response.status}")
        }
        val message = runCatching { JSONObject(response.body) }.getOrNull()
        val error = message?.optJSONObject("error")
        if (error != null) {
            // A modern header or capability error is a real failure, not a sign of an old server.
            val code = error.optInt("code")
            val unsupportedVersion = error.optJSONObject("data")?.has("supported") == true
            if (code in MODERN_ERRORS && !unsupportedVersion) {
                throw McpProtocolException(response.status, "MCP server rejected the request (code $code)")
            }
            return null
        }
        val versions = message?.optJSONObject("result")?.optJSONArray("supportedVersions") ?: return null
        if ((0 until versions.length()).none { versions.optString(it) == MODERN_VERSION }) return null
        session = candidate
        return candidate
    }

    private fun withMeta(params: JSONObject): JSONObject = JSONObject(params.toString()).put(
        "_meta",
        JSONObject()
            .put("io.modelcontextprotocol/protocolVersion", MODERN_VERSION)
            .put("io.modelcontextprotocol/clientInfo", JSONObject().put("name", "AIRI").put("version", clientVersion))
            .put("io.modelcontextprotocol/clientCapabilities", JSONObject()),
    )

    private suspend fun initialize(token: String): Session {
        val params = JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "AIRI").put("version", clientVersion))
        val (result, response) = rpc(token, null, "initialize", params)
        val opened = Session(
            id = response.header("Mcp-Session-Id"),
            protocolVersion = result.optString("protocolVersion").ifEmpty { PROTOCOL_VERSION },
            token = token,
        )
        val notification = JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized")
        val ack = http.exchange("POST", serverUrl, headers(token, opened), notification.toString()) { true }
        if (ack.status !in 200..299) throw McpProtocolException(ack.status, "MCP initialization was not accepted")
        session = opened
        return opened
    }

    private suspend fun rpc(
        token: String,
        active: Session?,
        method: String,
        params: JSONObject,
    ): Pair<JSONObject, McpHttpResponse> {
        val id = ids.incrementAndGet()
        val sent = if (active?.modern == true) withMeta(params) else params
        val payload = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", sent)
        val response = http.exchange("POST", serverUrl, headers(token, active, method, sent), payload.toString()) { isAnswer(it, id) }
        if (response.status !in 200..299) throw McpProtocolException(response.status, "MCP server returned HTTP ${response.status}")
        val message = runCatching { JSONObject(response.body) }.getOrNull()?.takeIf { it.optLong("id", -1L) == id }
            ?: throw McpProtocolException(response.status, "MCP server returned no answer")
        message.optJSONObject("error")?.let {
            throw McpProtocolException(200, it.optString("message").take(300).ifEmpty { "MCP request failed" })
        }
        val result = message.optJSONObject("result") ?: throw McpProtocolException(response.status, "MCP answer has no result")
        // AIRI declares no client capabilities, so it cannot answer a server that asks for input.
        if (result.optString("resultType") == "input_required") {
            throw McpProtocolException(200, "This tool needs interactive input, which AIRI does not support yet")
        }
        return result to response
    }

    private fun isAnswer(event: String, id: Long): Boolean = runCatching {
        val json = JSONObject(event)
        !json.has("method") && json.optLong("id", -1L) == id
    }.getOrDefault(false)

    private fun headers(
        token: String,
        active: Session?,
        method: String? = null,
        params: JSONObject? = null,
    ): Map<String, String> = buildMap {
        put("Authorization", "Bearer $token")
        put("Content-Type", "application/json")
        put("Accept", "application/json, text/event-stream")
        if (active != null) {
            put("MCP-Protocol-Version", active.protocolVersion)
            active.id?.let { put("Mcp-Session-Id", it) }
        }
        if (active?.modern == true && method != null) {
            put("Mcp-Method", method)
            if (method == "tools/call" && params != null) {
                val name = params.optString("name")
                put("Mcp-Name", McpParamHeader.encode(name))
                val arguments = params.optJSONObject("arguments")
                paramHeaders[name].orEmpty().forEach { mirrored ->
                    mirrored.value(arguments)?.let { put("Mcp-Param-${mirrored.name}", McpParamHeader.encode(it)) }
                }
            }
        }
    }

    private companion object {
        const val PROTOCOL_VERSION = "2025-06-18"
        const val MODERN_VERSION = "2026-07-28"
        val LEGACY_STATUSES = setOf(400, 404, 405)
        /** JSON-RPC codes the specification reserves for its own errors, from HeaderMismatch down. */
        val MODERN_ERRORS = -32099..-32020
        const val MAX_PAGES = 10
    }
}
