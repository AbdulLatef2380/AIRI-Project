package com.airi.assistant.agent.loop.tool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityExecutionGatewayTest {
    private fun request(
        schema: ToolSchema,
        exposed: Boolean = true,
        route: Boolean = true,
        enabled: Boolean = true,
        available: Boolean = true,
        authorized: Boolean = true,
        ready: Boolean = true,
        sandbox: Boolean = true,
        durable: Boolean = false,
        explicit: Boolean = false,
    ) = CapabilityExecutionGateway.Request(
        schema = schema,
        registered = true,
        exposed = exposed,
        dispatcherRouteAvailable = route,
        enabled = enabled,
        available = available,
        authorized = authorized,
        runtimeReady = ready,
        sandboxAvailable = sandbox,
        hasDurableExecutionContext = durable,
        explicitlyRequested = explicit,
    )

    @Test
    fun readOnlySearchIsAdmittedWithoutDurableContext() {
        val decision = CapabilityExecutionGateway.evaluate(request(BuiltinTools.WEB_SEARCH))

        assertEquals(CapabilityExecutionGateway.State.ADMITTED, decision.state)
        assertEquals(AgentLoopSideEffectPolicy.Decision.ALLOW_READ, decision.policy)
        assertTrue(!decision.requiresApproval)
    }

    @Test
    fun localArtifactRequiresDurableOwnershipButNotApprovalByGateway() {
        val denied = CapabilityExecutionGateway.evaluate(request(BuiltinTools.GENERATE_PDF))
        assertEquals(CapabilityExecutionGateway.State.DURABLE_CONTEXT_REQUIRED, denied.state)

        val admitted = CapabilityExecutionGateway.evaluate(request(BuiltinTools.GENERATE_PDF, durable = true))
        assertEquals(CapabilityExecutionGateway.State.ADMITTED, admitted.state)
        assertEquals(AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_ARTIFACT_WRITE, admitted.policy)
        assertTrue(!admitted.requiresApproval)
    }

    @Test
    fun missingExposureRouteOrRuntimeReadinessFailsClosed() {
        assertEquals(
            CapabilityExecutionGateway.State.NOT_EXPOSED,
            CapabilityExecutionGateway.evaluate(request(BuiltinTools.WEB_SEARCH, exposed = false)).state,
        )
        assertEquals(
            CapabilityExecutionGateway.State.NOT_READY,
            CapabilityExecutionGateway.evaluate(request(BuiltinTools.WEB_SEARCH, route = false)).state,
        )
        assertEquals(
            CapabilityExecutionGateway.State.NOT_READY,
            CapabilityExecutionGateway.evaluate(request(BuiltinTools.WEB_SEARCH, ready = false)).state,
        )
    }

    @Test
    fun skillCannotBypassSandboxAndSensitiveActionRemainsApprovalRequired() {
        val skill = ToolSchema("skill_research", "Read-only skill")
        assertEquals(
            CapabilityExecutionGateway.State.SANDBOX_REQUIRED,
            CapabilityExecutionGateway.evaluate(request(skill, sandbox = false)).state,
        )

        val device = CapabilityExecutionGateway.evaluate(
            request(BuiltinTools.CALENDAR_CREATE, durable = true),
        )
        assertEquals(CapabilityExecutionGateway.State.APPROVAL_REQUIRED, device.state)
        assertEquals(AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_CALENDAR_CREATE, device.policy)
        assertTrue(device.requiresApproval)
    }

    @Test
    fun registrationEnabledAvailabilityAndAuthorizationAreIndependent() {
        val schema = BuiltinTools.WEB_SEARCH
        assertEquals(
            CapabilityExecutionGateway.State.DISABLED,
            CapabilityExecutionGateway.evaluate(request(schema, enabled = false)).state,
        )
        assertEquals(
            CapabilityExecutionGateway.State.UNAVAILABLE,
            CapabilityExecutionGateway.evaluate(request(schema, available = false)).state,
        )
        assertEquals(
            CapabilityExecutionGateway.State.UNAUTHORIZED,
            CapabilityExecutionGateway.evaluate(request(schema, authorized = false)).state,
        )
    }
}
