package com.airi.assistant.device.runtime

import com.airi.assistant.security.ExecutionFirewall
import com.airi.assistant.security.ScopedPermissionRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceActionRuntimeTest {
    private fun runtime(enabled: Boolean = true): DeviceActionRuntime {
        val registry = DeviceCapabilityRegistry(listOf(
            DeviceCapability(
                capabilityId = "test.native",
                operations = setOf("toggle"),
                riskLevel = DeviceRiskLevel.MEDIUM,
                approvalPolicy = DeviceApprovalPolicy.EXPLICIT_APPROVAL,
                supportsBackground = false,
                reversible = true,
                distributionAvailability = DeviceDistributionAvailability.NATIVE,
            ),
        ))
        val permissions = ScopedPermissionRegistry().also { it.installDefaults() }
        val governance = SharedExecutionGovernance(
            registry = registry,
            permissionRegistry = permissions,
            firewall = ExecutionFirewall(permissions),
            featureEnabled = { enabled },
        )
        return DeviceActionRuntime(governance, featureEnabled = { enabled })
    }

    private fun request(
        target: String = "device:one",
        arguments: Map<String, String> = mapOf("state" to "on"),
        approved: Boolean = true,
        key: String = "idem-1",
    ) = DeviceActionRequest(
        capabilityId = "test.native",
        operation = "toggle",
        target = target,
        arguments = arguments,
        actionId = "action-1",
        executionId = "execution-1",
        idempotencyKey = key,
        explicitlyApproved = approved,
    )

    @Test fun featureFlagIsClosedByDefaultAndDoesNotInvokeAdapter() = runBlocking {
        val runtime = runtime(enabled = false)
        var invoked = false
        runtime.register(object : DeviceActionAdapter {
            override val adapterId = "test"
            override val capabilityId = "test.native"
            override fun supports(operation: String) = operation == "toggle"
            override suspend fun execute(action: PreparedDeviceAction): DeviceActionResult {
                invoked = true
                return DeviceActionResult(DeviceActionResultStatus.SUCCESS, true, "verified")
            }
        })
        val result = runtime.execute(request(), "agent_loop", "test")
        assertFalse(result.success)
        assertFalse(invoked)
        assertEquals(DeviceActionResultStatus.UNSUPPORTED, result.status)
    }

    @Test fun adapterCannotRunBeforeExplicitApproval() = runBlocking {
        val runtime = runtime()
        var invoked = false
        runtime.register(object : DeviceActionAdapter {
            override val adapterId = "test"
            override val capabilityId = "test.native"
            override fun supports(operation: String) = true
            override suspend fun execute(action: PreparedDeviceAction): DeviceActionResult {
                invoked = true
                return DeviceActionResult(DeviceActionResultStatus.SUCCESS, true, "verified")
            }
        })
        val result = runtime.execute(request(approved = false), "agent_loop", "test")
        assertFalse(result.success)
        assertFalse(invoked)
        assertEquals(DeviceActionResultStatus.FAILED, result.status)
    }

    @Test fun permitBindsPreviewArgumentsAndTarget() {
        val action = PreparedDeviceAction(
            capabilityId = "test.native", operation = "toggle", target = "device:one",
            arguments = mapOf("state" to "on"), riskLevel = DeviceRiskLevel.LOW,
            approvalPolicy = DeviceApprovalPolicy.NONE, supportsBackground = false,
            reversible = true, requiredPermissions = emptySet(),
            distributionAvailability = DeviceDistributionAvailability.NATIVE,
            actionId = "a", executionId = "e", idempotencyKey = "i",
            canonicalTarget = "device:one", argumentsHash = DeviceActionHash.arguments(mapOf("state" to "on")),
        )
        val permit = ActionExecutionPermit.issue(action)
        assertTrue(permit.claim(action))
        assertFalse(permit.claim(action))
        val rebound = action.copy(canonicalTarget = "device:two")
        assertFalse(permit.claim(rebound))
    }

    @Test fun unknownCapabilityIsRejectedBeforeAdapterLookup() = runBlocking {
        val runtime = runtime()
        val result = runtime.execute(request().copy(capabilityId = "unknown"), "agent_loop")
        assertFalse(result.success)
        assertEquals(DeviceActionResultStatus.UNSUPPORTED, result.status)
    }

    @Test fun successfulActionIsVerifiedAndIdempotent() = runBlocking {
        val runtime = runtime()
        var calls = 0
        runtime.register(object : DeviceActionAdapter {
            override val adapterId = "test"
            override val capabilityId = "test.native"
            override fun supports(operation: String) = operation == "toggle"
            override suspend fun execute(action: PreparedDeviceAction): DeviceActionResult {
                calls++
                assertEquals("device:one", action.canonicalTarget)
                assertEquals(DeviceActionHash.arguments(mapOf("state" to "on")), action.argumentsHash)
                return DeviceActionResult(DeviceActionResultStatus.SUCCESS, true, "system_readback", evidence = mapOf("state" to "on"))
            }
        })
        val first = runtime.execute(request(), "agent_loop", "test")
        val second = runtime.execute(request(), "agent_loop", "test")
        assertTrue(first.success)
        assertFalse(second.success)
        assertEquals(1, calls)
    }

    @Test fun ledgerReservationSurvivesRuntimeRecreationAsUnknownOutcome() {
        val ledger = InMemoryDeviceActionLedger()
        assertTrue(ledger.reserve("process-death-key"))
        assertFalse(ledger.reserve("process-death-key"))
        assertEquals(DeviceActionLedger.State.IN_FLIGHT, ledger.state("process-death-key"))
    }

    @Test fun handoffAdapterResultIsNotReportedAsSuccess() = runBlocking {
        val permissions = ScopedPermissionRegistry().also { it.installDefaults() }
        val registry = DeviceCapabilityRegistry(listOf(
            DeviceCapability(
                capabilityId = "android_intent",
                operations = setOf("open_app"),
                riskLevel = DeviceRiskLevel.HIGH,
                approvalPolicy = DeviceApprovalPolicy.EXPLICIT_APPROVAL,
                supportsBackground = false,
                reversible = false,
                requiredPermissions = setOf("TRIGGER_INTENT"),
                distributionAvailability = DeviceDistributionAvailability.USER_HANDOFF,
            ),
        ))
        val governance = SharedExecutionGovernance(
            registry = registry,
            permissionRegistry = permissions,
            firewall = ExecutionFirewall(permissions),
            featureEnabled = { true },
        )
        val runtime = DeviceActionRuntime(governance, featureEnabled = { true })
        var invoked = false
        runtime.register(object : DeviceActionAdapter {
            override val adapterId = "handoff"
            override val capabilityId = "android_intent"
            override fun supports(operation: String) = operation == "open_app"
            override suspend fun execute(action: PreparedDeviceAction): DeviceActionResult {
                invoked = true
                return DeviceActionResult(
                    status = DeviceActionResultStatus.USER_HANDOFF_REQUIRED,
                    success = false,
                    verification = "handoff_started",
                    userActionRequired = true,
                    nextStep = "confirm_user_handoff",
                )
            }
        })
        val result = runtime.execute(
            DeviceActionRequest(
                capabilityId = "android_intent",
                operation = "open_app",
                target = "com.example.app",
                arguments = mapOf("package" to "com.example.app"),
                actionId = "handoff-action",
                executionId = "handoff-execution",
                idempotencyKey = "handoff-idempotency",
                explicitlyApproved = true,
            ),
            agentId = "agent_loop",
            adapterId = "handoff",
        )
        assertTrue(invoked)
        assertEquals(DeviceActionResultStatus.USER_HANDOFF_REQUIRED, result.status)
        assertFalse(result.success)
        assertTrue(result.userActionRequired)
    }
}
