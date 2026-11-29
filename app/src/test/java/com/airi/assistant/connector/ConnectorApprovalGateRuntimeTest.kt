package com.airi.assistant.connector

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorApprovalGateRuntimeTest {

    private class FakeGate(var claimed: Boolean = true) : ConnectorApprovalGate {
        var requests = 0
        override fun request(connectorId: String, action: ConnectorAgentAction, input: ConnectorInput): ConnectorOutput {
            requests++
            return ConnectorOutput.ApprovalRequired("a1", "t", "r", "s", 10_000L, "approve?")
        }
        override fun isClaimedContinuation(connectorId: String, input: ConnectorInput) = claimed
    }

    private class WriteConnector(
        override val id: String = "w",
        private val approvalCapable: Boolean = true,
        private val grantedScopes: Set<String>? = null,
        private val requiredScopes: Set<String> = emptySet(),
    ) : Connector {
        override val name = id
        override val description = "test"
        override val type = ConnectorType.MCP
        private val flow = MutableStateFlow(ConnectorState(connected = true, healthy = true, grantedScopes = grantedScopes))
        var executeCalls = 0
        override fun meta() = ConnectorMeta(id, name, description, type)
        override fun state() = flow
        override suspend fun connect() = flow.value
        override suspend fun disconnect() { flow.value = ConnectorState(connected = false, healthy = false) }
        override fun agentActions() = listOf(
            ConnectorAgentAction(
                id = "write", description = "write", permission = ConnectorPermissionLevel.WRITE,
                supportsApprovedContinuation = approvalCapable,
                providerGrants = requiredScopes.map { ConnectorProviderGrant(ConnectorProviderGrantKind.OAUTH_SCOPE, it) },
            )
        )
        override suspend fun execute(input: ConnectorInput): ConnectorOutput {
            executeCalls++
            return ConnectorOutput.Success("done")
        }
    }

    private fun exec(continuation: String? = null) = ConnectorExecutionContext(
        projectId = null, taskId = "t", missionId = "m", runId = "r", stepId = "s",
        idempotencyKey = "k", continuationId = continuation,
    )

    private fun manager(c: Connector, gate: ConnectorApprovalGate?): ConnectorRuntimeManager {
        val registry = ConnectorRegistry().apply { register(c) }
        val profiles = InMemoryConnectorAccessProfileStore().apply { set(c.id, ConnectorAccessProfile.FULL_ACCESS) }
        return ConnectorRuntimeManager(registry, profiles, approvalGate = gate)
    }

    @Test fun firstWriteCallRequestsApprovalAndDoesNotExecute() = runBlocking {
        val c = WriteConnector(); val gate = FakeGate()
        val out = manager(c, gate).execute("w", ConnectorInput(action = "write", authorizationActionId = "write", execution = exec()))
        assertTrue(out is ConnectorOutput.ApprovalRequired)
        assertEquals(1, gate.requests)
        assertEquals(0, c.executeCalls)
    }

    @Test fun withoutGateWriteStaysBlocked() = runBlocking {
        val c = WriteConnector()
        val out = manager(c, null).execute("w", ConnectorInput(action = "write", authorizationActionId = "write", execution = exec()))
        assertEquals("approval_required", (out as ConnectorOutput.Failure).code)
        assertEquals(0, c.executeCalls)
    }

    @Test fun nonApprovalCapableActionNeverAsksForApproval() = runBlocking {
        val c = WriteConnector(approvalCapable = false); val gate = FakeGate()
        val out = manager(c, gate).execute("w", ConnectorInput(action = "write", authorizationActionId = "write", execution = exec()))
        assertEquals("approval_required", (out as ConnectorOutput.Failure).code)
        assertEquals(0, gate.requests)
    }

    @Test fun staleContinuationIsRejectedWithoutExecuting() = runBlocking {
        val c = WriteConnector(); val gate = FakeGate(claimed = false)
        val out = manager(c, gate).executeApprovedContinuation(
            "w", ConnectorInput(action = "write", authorizationActionId = "write", execution = exec("cont")),
        )
        assertEquals("invalid_approved_continuation", (out as ConnectorOutput.Failure).code)
        assertFalse(out.retryable)
        assertEquals(0, c.executeCalls)
    }

    @Test fun claimedContinuationExecutesOnce() = runBlocking {
        val c = WriteConnector(); val gate = FakeGate(claimed = true)
        val out = manager(c, gate).executeApprovedContinuation(
            "w", ConnectorInput(action = "write", authorizationActionId = "write", execution = exec("cont")),
        )
        assertTrue(out is ConnectorOutput.Success)
        assertEquals(1, c.executeCalls)
    }

    @Test fun missingProviderScopeBlocksBeforeAnyApprovalIsRequested() = runBlocking {
        val c = WriteConnector(grantedScopes = setOf("read"), requiredScopes = setOf("write"))
        val gate = FakeGate()
        val out = manager(c, gate).execute("w", ConnectorInput(action = "write", authorizationActionId = "write", execution = exec()))
        val failure = out as ConnectorOutput.Failure
        assertEquals("authorization_required", failure.code)
        assertFalse(failure.retryable)
        assertEquals(0, gate.requests)
    }
}
