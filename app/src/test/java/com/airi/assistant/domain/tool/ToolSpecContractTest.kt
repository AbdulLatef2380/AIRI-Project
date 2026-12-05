package com.airi.assistant.domain.tool

import org.junit.Assert.assertEquals
import org.junit.Test
import com.airi.assistant.agent.loop.tool.ToolSchema
import com.airi.assistant.agent.loop.tool.ToolSpecAdapter

class ToolSpecContractTest {
    @Test
    fun argumentNamesRemainUniqueAndTyped() {
        val spec = ToolSpec(
            id = "calendar_read",
            capability = "calendar_read",
            risk = ToolSpec.Risk.READ,
            privacy = ToolSpec.PrivacyBoundary.CLOUD_ALLOWED,
            requiresConfirmation = false,
            idempotent = true,
            handlerKey = "calendar.read",
            arguments = listOf(
                ArgumentSpec("date", ArgumentSpec.Type.DATE, required = true),
                ArgumentSpec("limit", ArgumentSpec.Type.INTEGER, required = false,
                    constraints = ArgumentSpec.Constraints(minLength = 1, maxLength = 3)),
            ),
        )
        assertEquals(listOf("date", "limit"), spec.arguments.map { it.name })
    }

    @Test
    fun riskMarkerDoesNotBecomeAConfirmationGrant() {
        val privateDraft = ToolSpecAdapter.fromSchema(
            ToolSchema(
                name = "write_file",
                description = "Create a private draft",
                dangerous = true,
                sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
                actionClass = ToolSchema.ActionClass.READ,
            )
        )
        val externalMutation = ToolSpecAdapter.fromSchema(
            ToolSchema(
                name = "connector_send_message",
                description = "Send a message",
                dangerous = true,
                sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION,
                actionClass = ToolSchema.ActionClass.HIGH_IMPACT,
            )
        )

        assertEquals(false, privateDraft.requiresConfirmation)
        assertEquals(true, externalMutation.requiresConfirmation)
    }
}
