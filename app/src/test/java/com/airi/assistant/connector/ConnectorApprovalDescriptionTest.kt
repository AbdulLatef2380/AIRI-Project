package com.airi.assistant.connector

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorApprovalDescriptionTest {
    private val action = ConnectorAgentAction(id = "send_message", description = "d", permission = ConnectorPermissionLevel.WRITE)

    @Test fun showsRealFrozenParametersWithoutInternalToolKey() {
        val text = ConnectorApprovalDescription.build(
            "telegram", action,
            ConnectorInput(action = "send_message", params = mapOf("chat_id" to "42", "tool" to "internal", "text" to "hello")),
        )
        assertTrue(text.contains("chat_id=42"))
        assertTrue(text.contains("text=hello"))
        assertFalse(text.contains("internal"))
    }

    @Test fun longValuesAreClippedToASingleBoundedLine() {
        val text = ConnectorApprovalDescription.build(
            "telegram", action,
            ConnectorInput(action = "send_message", params = mapOf("text" to "a\n".repeat(500))),
        )
        assertFalse(text.contains('\n'))
        assertTrue(text.length < 260)
        assertTrue(text.endsWith("…"))
    }
}
