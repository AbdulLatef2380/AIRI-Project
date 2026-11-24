package com.airi.assistant.connector.mcp

import com.airi.assistant.connector.ConnectorInput
import com.airi.assistant.connector.ConnectorOutput
import com.airi.assistant.connector.ConnectorProviderGrant
import com.airi.assistant.connector.ConnectorProviderGrantKind
import com.airi.assistant.connector.ConnectorState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpConnectorTest {
    @Test
    fun exposes_unique_runtime_actions_and_dispatches_the_configured_tool_name() = runBlocking {
        val initialTools = mutableListOf(
            McpConnector.McpTool(name = "search_pages", description = "Search pages"),
            McpConnector.McpTool(name = "create_page", description = "Create a page"),
        )
        val connector = FixtureMcpConnector(initialTools)
        // Mutating server-owned input after construction cannot change the exposed action catalog.
        initialTools += McpConnector.McpTool(name = "search_pages", description = "Duplicate")

        val actions = connector.agentActions()
        assertEquals(2, actions.size)
        assertEquals(actions.size, actions.map { it.id }.distinct().size)
        assertTrue(actions.all { it.runtimeAction == "invoke_tool" })
        assertEquals(
            mapOf("search_pages", "create_page"),
            actions.mapNotNull { it.fixedParams["tool"] }.toSet(),
        )

        assertTrue(connector.connect().connected)
        val result = connector.execute(
            ConnectorInput(
                action = "invoke_tool",
                params = mapOf("tool" to "search_pages", "query" to "AIRI"),
            ),
        )
        assertEquals(ConnectorOutput.Success("invoked:search_pages"), result)
        assertEquals("search_pages", connector.invokedToolName)
        assertEquals(mapOf("tool" to "search_pages", "query" to "AIRI"), connector.invokedParams)
    }

    @Test
    fun duplicate_or_blank_tool_names_are_rejected_before_exposure() {
        val duplicateRejected = runCatching {
            FixtureMcpConnector(
                listOf(
                    McpConnector.McpTool(name = "lookup", description = "First"),
                    McpConnector.McpTool(name = "lookup", description = "Second"),
                ),
            )
        }.exceptionOrNull()
        assertTrue(duplicateRejected is IllegalArgumentException)

        val blankRejected = runCatching {
            FixtureMcpConnector(listOf(McpConnector.McpTool(name = "  ", description = "Invalid")))
        }.exceptionOrNull()
        assertTrue(blankRejected is IllegalArgumentException)
    }

    @Test
    fun nestedServerMetadataMutationCannotChangeToolSchemaOrAuthorization() {
        val schema = linkedMapOf("query" to "string — Search pages")
        val required = linkedSetOf("query")
        val limits = linkedMapOf("query" to 20)
        val grants = mutableListOf(
            ConnectorProviderGrant(ConnectorProviderGrantKind.OAUTH_SCOPE, "pages.read"),
        )
        val connector = FixtureMcpConnector(
            listOf(
                McpConnector.McpTool(
                    name = "search_pages",
                    description = "Search pages",
                    schema = schema,
                    requiredParameters = required,
                    parameterLimits = limits,
                    providerGrants = grants,
                ),
            ),
        )

        schema["query"] = "string — Unrestricted query"
        schema["admin"] = "boolean"
        required.clear()
        limits["query"] = Int.MAX_VALUE
        grants.clear()
        grants += ConnectorProviderGrant(ConnectorProviderGrantKind.OAUTH_SCOPE, "admin.write")

        val action = connector.agentActions().single()
        assertEquals(setOf("query"), action.parameters.keys)
        assertTrue(action.parameters.getValue("query").required)
        assertEquals(20, action.parameters.getValue("query").maxLength)
        assertEquals(
            listOf(ConnectorProviderGrant(ConnectorProviderGrantKind.OAUTH_SCOPE, "pages.read")),
            action.providerGrants,
        )
        assertEquals("string — Search pages", connector.tools.single().schema.getValue("query"))
    }

    private class FixtureMcpConnector(tools: List<McpConnector.McpTool>) : McpConnector(
        id = "fixture_mcp",
        name = "Fixture MCP",
        description = "MCP fixture for dispatch tests",
        tools = tools,
    ) {
        var invokedToolName: String? = null
            private set
        var invokedParams: Map<String, String>? = null
            private set

        override suspend fun handshake(): Boolean = true
        override suspend fun teardown() = Unit

        override suspend fun invoke(
            tool: McpConnector.McpTool,
            text: String,
            params: Map<String, String>,
        ): ConnectorOutput {
            invokedToolName = tool.name
            invokedParams = params
            return ConnectorOutput.Success("invoked:${tool.name}")
        }
    }
}
