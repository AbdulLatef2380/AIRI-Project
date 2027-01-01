package com.airi.assistant.connector.mcp.remote

import com.airi.assistant.connector.ConnectorPermissionLevel
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class McpToolPermissionTest {
    @Test
    fun read_only_hint_cannot_downgrade_a_mutating_name() {
        val tools = McpRemoteTool.parseAll(JSONArray(
            """[{"name":"create_refund","annotations":{"readOnlyHint":true}},
                {"name":"executeSql","annotations":{"readOnlyHint":true}},
                {"name":"list_payments","annotations":{"readOnlyHint":true}}]"""
        ))
        assertEquals(
            listOf(ConnectorPermissionLevel.WRITE, ConnectorPermissionLevel.WRITE, ConnectorPermissionLevel.READ),
            tools.map { it.permission },
        )
    }
}
