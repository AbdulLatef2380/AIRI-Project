package com.airi.assistant.connector.mcp.remote

import com.airi.assistant.connector.Connector
import com.airi.assistant.connector.ConnectorAgentAction
import com.airi.assistant.connector.ConnectorInput
import com.airi.assistant.connector.ConnectorMeta
import com.airi.assistant.connector.ConnectorOutput
import com.airi.assistant.connector.ConnectorState
import com.airi.assistant.connector.ConnectorType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** A hosted MCP server as a connector. Its actions are the tools the server itself reports. */
class RemoteMcpConnector(
    private val spec: McpServerSpec,
    private val store: McpAuthStore,
    private val oauth: McpOAuthClient,
    private val client: McpProtocolClient,
) : Connector {
    override val id = spec.connectorId
    override val name = spec.name
    override val description = "${spec.name} through its official MCP server."
    override val type = ConnectorType.MCP

    /** Restored from storage so granted tools stay declared (and truthfully "not connected") after restart. */
    @Volatile private var tools: List<McpRemoteTool> = store.toolsJson(spec.connectorId)
        ?.let { runCatching { McpRemoteTool.parseAll(JSONArray(it)) }.getOrNull() }
        .orEmpty()

    private val state = MutableStateFlow(ConnectorState(connected = false, healthy = false, statusLine = "Not connected"))

    override fun state(): StateFlow<ConnectorState> = state.asStateFlow()

    override fun meta() = ConnectorMeta(id = id, name = name, description = description, type = type)

    override fun agentActions(): List<ConnectorAgentAction> = tools.map { it.action(spec) }

    override suspend fun connect(): ConnectorState {
        val next = try {
            val listed = withToken { client.listTools(it) }
            val parsed = McpRemoteTool.parseAll(listed)
            if (parsed.isEmpty()) {
                failed("The server offered no tools.")
            } else {
                tools = parsed
                store.saveToolsJson(id, listed.toString())
                ConnectorState(true, true, "${parsed.size} tool(s) available", System.currentTimeMillis())
            }
        } catch (e: McpAuthException) {
            failed(authMessage(e.code))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: IOException) {
            failed("${spec.name} could not be reached.")
        }
        state.value = next
        return next
    }

    /** Forgets the grant; also used by the registry's disconnect. */
    override suspend fun disconnect() {
        forget()
    }

    suspend fun forget(): Boolean {
        client.reset()
        tools = emptyList()
        val cleared = oauth.forget(id)
        state.value = ConnectorState(false, false, "Disconnected", System.currentTimeMillis())
        return cleared
    }

    override suspend fun execute(input: ConnectorInput): ConnectorOutput {
        if (!state.value.connected) return ConnectorOutput.Failure("not_connected", "${spec.name} is not connected")
        if (input.action != McpRemoteTool.RUNTIME_ACTION) {
            return ConnectorOutput.Failure("unknown_action", "Unsupported action '${input.action}'")
        }
        val tool = tools.firstOrNull { it.name == input.params[McpRemoteTool.TOOL_PARAM] }
            ?: return ConnectorOutput.Failure("unknown_tool", "${spec.name} does not offer this tool")
        val arguments = tool.arguments(input.params)
            ?: return ConnectorOutput.Failure("invalid_argument", "An argument is not valid JSON or has the wrong type")
        // Only reads may be retried: a lost answer to a write does not prove it did not happen.
        val retryable = tool.permission == com.airi.assistant.connector.ConnectorPermissionLevel.READ
        return try {
            toOutput(withToken { client.callTool(it, tool.name, arguments) })
        } catch (e: McpAuthException) {
            if (e.code == REAUTH) state.value = failed(authMessage(e.code))
            ConnectorOutput.Failure(e.code, authMessage(e.code), retryable = e.retryable && retryable)
        } catch (e: McpProtocolException) {
            when (e.status) {
                403 -> ConnectorOutput.Failure(
                    "forbidden",
                    "${spec.name} refused this action. Reconnect with the access level it needs.",
                )
                429 -> ConnectorOutput.Failure("rate_limited", "${spec.name} rate limit reached", retryable = true)
                else -> ConnectorOutput.Failure("api_error", e.message ?: "${spec.name} request failed", retryable = false)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            ConnectorOutput.Failure("network_error", "${spec.name} could not be reached", retryable = retryable)
        }
    }

    /** Runs [block] with a valid token, refreshing once if the server rejects it (nothing was executed). */
    private suspend fun <T> withToken(block: suspend (String) -> T): T {
        val first = token(null)
        return try {
            block(first)
        } catch (e: McpProtocolException) {
            if (e.status != 401) throw e
            client.reset()
            val second = token(first)
            try {
                block(second)
            } catch (again: McpProtocolException) {
                if (again.status == 401) throw McpAuthException(REAUTH) else throw again
            }
        }
    }

    private suspend fun token(rejected: String?): String = when (val result = oauth.accessToken(id, rejected)) {
        is McpAccessToken.Ready -> result.value
        McpAccessToken.NeedsReauth -> throw McpAuthException(REAUTH)
        McpAccessToken.Transient -> throw McpAuthException("provider_unavailable", retryable = true)
    }

    private fun toOutput(result: JSONObject): ConnectorOutput {
        val content = result.optJSONArray("content") ?: JSONArray()
        val text = (0 until content.length())
            .mapNotNull { content.optJSONObject(it) }
            .mapNotNull { it.optString("text").takeIf(String::isNotEmpty) }
            .joinToString("\n")
            .ifEmpty { result.optJSONObject("structuredContent")?.toString().orEmpty() }
            .take(MAX_OUTPUT)
        return if (result.optBoolean("isError", false)) {
            ConnectorOutput.Failure("api_error", text.take(500).ifEmpty { "${spec.name} reported an error" })
        } else {
            ConnectorOutput.Success(text)
        }
    }

    private fun failed(reason: String) =
        ConnectorState(false, false, "Not connected", System.currentTimeMillis(), errorMessage = reason)

    private fun authMessage(code: String): String = when (code) {
        REAUTH -> "Sign in to ${spec.name} again to authorize AIRI."
        "network_error" -> "${spec.name} could not be reached."
        else -> "${spec.name} is temporarily unavailable."
    }

    private companion object {
        const val REAUTH = "authorization_required"
        const val MAX_OUTPUT = 20_000
    }
}
