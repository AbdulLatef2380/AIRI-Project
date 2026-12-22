package com.airi.assistant.connector

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorApprovalDescriptionTest {
    private val action = ConnectorAgentAction(id = "send_message", description = "d", permission = ConnectorPermissionLevel.WRITE)

    @Test fun showsRealFrozenParametersWithoutInternalToolKey() {
        val text = ConnectorApprovalDescription.build(
            "telegram", action,
            ConnectorInput(action = "send_message", params = mapOf("chat_id" to "42", "tool" to "internal", "text" to "hello")),
        )!!
        assertTrue(text.contains("chat_id=\"42\""))
        assertTrue(text.contains("text=\"hello\""))
        assertFalse(text.contains("internal"))
    }

    @Test fun longValuesRemainFullyReviewableAndControlCharactersAreEscaped() {
        val body = "a\n".repeat(500) + "visible-end-marker"
        val text = ConnectorApprovalDescription.build(
            "telegram", action,
            ConnectorInput(action = "send_message", params = mapOf("text" to body)),
        )!!
        assertTrue(text.contains("\\n"))
        assertTrue(text.endsWith("visible-end-marker\""))
        assertTrue(text.length > 1_000)
        assertFalse(text.contains("…"))
    }

    @Test fun allParametersAreShownEvenWhenThereAreMoreThanEight() {
        val params = (1..9).associate { "field_$it" to "value_$it" }
        val text = ConnectorApprovalDescription.build(
            "provider", action, ConnectorInput(action = action.id, params = params),
        )!!
        assertTrue(text.contains("field_9=\"value_9\""))
    }

    @Test fun payloadOverReviewLimitIsRejectedWithoutBuildingAnUnboundedDescription() {
        val tooLarge = "x".repeat(com.airi.assistant.agent.durable.TaskApproval.MAX_DESCRIPTION_CHARS + 1)
        val description = ConnectorApprovalDescription.build(
            "provider", action, ConnectorInput(action = action.id, params = mapOf("body" to tooLarge)),
        )
        assertNull("oversized payload must fail closed before the approval manager is called", description)
    }
}
