package com.airi.assistant.connector.mcp

import com.airi.assistant.connector.Connector
import com.airi.assistant.connector.ConnectorInput
import com.airi.assistant.connector.ConnectorMeta
import com.airi.assistant.connector.ConnectorOutput
import com.airi.assistant.connector.ConnectorState
import com.airi.assistant.connector.ConnectorType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CancellationException

/**
 * Abstract base for Model Context Protocol connectors.
 *
 * MCP servers are an extensible plugin surface — each remote MCP server
 * maps to one [McpConnector]. This base class handles the boilerplate
 * (state flow, lifecycle, action dispatch) so concrete subclasses only
 * implement the transport (stdio, http+sse, etc.).
 *
 * Concrete implementations must provide a real authenticated transport and
 * may be registered only after their configuration is available.
 */
abstract class McpConnector(
    final override val id: String,
    final override val name: String,
    final override val description: String,
    tools: List<McpTool>,
) : Connector {

    /** Deep snapshot and validate server metadata before exposing tool actions. */
    val tools: List<McpTool> = java.util.Collections.unmodifiableList(tools.map(::snapshotTool))

    private fun snapshotTool(tool: McpTool): McpTool = tool.copy(
        schema = java.util.Collections.unmodifiableMap(LinkedHashMap(tool.schema)),
        requiredParameters = java.util.Collections.unmodifiableSet(LinkedHashSet(tool.requiredParameters)),
        parameterLimits = java.util.Collections.unmodifiableMap(LinkedHashMap(tool.parameterLimits)),
        providerGrants = java.util.Collections.unmodifiableList(tool.providerGrants.toList()),
    )

    init {
        require(this.tools.all { it.name.isNotBlank() }) { "MCP tool names must not be blank" }
        require(this.tools.map { it.name }.distinct().size == this.tools.size) {
            "MCP tool names must be unique within a connector"
        }
    }

    final override val type: ConnectorType = ConnectorType.MCP

    private val _state = MutableStateFlow(
        ConnectorState(
            connected = false, healthy = false,
            statusLine = "Not connected",
        )
    )

    final override fun meta() = ConnectorMeta(
        id = id, name = name, description = description, type = type,
        tags = tools.map { it.name },
    )

    final override fun state(): StateFlow<ConnectorState> = _state.asStateFlow()

    /** Expose each authenticated MCP tool through the canonical connector bridge. */
    override fun agentActions() = tools.map { tool ->
        com.airi.assistant.connector.ConnectorAgentAction(
            id = "mcp_tool_${tool.name}",
            description = tool.description,
            parameters = tool.schema.mapValues { (name, descriptor) ->
                val rawType = descriptor.substringBefore(" —").substringBefore(' ').lowercase()
                val supportedType = rawType.takeIf { it in setOf("string", "integer", "int", "number", "boolean", "object", "array") }
                    ?: "string"
                com.airi.assistant.connector.ConnectorAgentParameter(
                    type = supportedType,
                    description = descriptor.substringAfter(" —", descriptor),
                    required = name in tool.requiredParameters,
                    maxLength = tool.parameterLimits[name],
                )
            },
            surfaceId = if (id == "notion_mcp") "notion" else id,
            runtimeAction = "invoke_tool",
            fixedParams = mapOf("tool" to tool.name),
            permission = tool.permission,
            requiresConfirmation = tool.requiresConfirmation,
            providerGrants = tool.providerGrants,
        )
    }

    final override suspend fun connect(): ConnectorState {
        val ok = runCatching { handshake() }.getOrDefault(false)
        _state.value = ConnectorState(
            connected = ok, healthy = ok,
            statusLine = if (ok) "${tools.size} tool(s) available" else "Handshake failed",
            lastUpdatedMs = System.currentTimeMillis(),
        )
        return _state.value
    }

    final override suspend fun disconnect() {
        runCatching { teardown() }
        _state.value = _state.value.copy(
            connected = false, healthy = false, statusLine = "Disconnected",
            lastUpdatedMs = System.currentTimeMillis(),
        )
    }

    final override suspend fun execute(input: ConnectorInput): ConnectorOutput {
        if (!_state.value.connected) {
            return ConnectorOutput.Failure(
                code = "not_connected", message = "MCP server '$id' is not connected",
                retryable = true,
            )
        }
        if (input.action != "invoke_tool") {
            return ConnectorOutput.Failure(
                code = "unknown_action",
                message = "McpConnector accepts only 'invoke_tool' (got '${input.action}')",
            )
        }
        val toolName = input.params["tool"] ?: return ConnectorOutput.Failure(
            code = "bad_input", message = "Missing 'tool' param",
        )
        val tool = tools.firstOrNull { it.name == toolName }
            ?: return ConnectorOutput.Failure(
                code = "unknown_tool", message = "Tool '$toolName' not found on '$id'",
            )
        return try {
            invoke(tool, input.text, input.params)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ConnectorOutput.Failure(
                code = "tool_failed",
                message = "${tool.name}: ${e.message ?: e.javaClass.simpleName}",
                retryable = true,
            )
        }
    }

    /** Subclass: open the transport, perform MCP handshake, return true
     *  on success. Throws on hard errors (caller catches). */
    protected abstract suspend fun handshake(): Boolean

    /** Subclass: close transport. Best-effort. */
    protected abstract suspend fun teardown()

    /** Subclass: actually invoke the named tool. */
    protected abstract suspend fun invoke(
        tool: McpTool,
        text: String,
        params: Map<String, String>,
    ): ConnectorOutput

    data class McpTool(
        val name: String,
        val description: String,
        val schema: Map<String, String> = emptyMap(),
        val requiredParameters: Set<String> = emptySet(),
        val parameterLimits: Map<String, Int> = emptyMap(),
        val permission: com.airi.assistant.connector.ConnectorPermissionLevel =
            com.airi.assistant.connector.ConnectorPermissionLevel.READ,
        val requiresConfirmation: Boolean = permission != com.airi.assistant.connector.ConnectorPermissionLevel.READ,
        val providerGrants: List<com.airi.assistant.connector.ConnectorProviderGrant> = emptyList(),
    )
}
