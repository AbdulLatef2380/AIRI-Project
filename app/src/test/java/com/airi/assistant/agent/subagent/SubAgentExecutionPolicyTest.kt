package com.airi.assistant.agent.subagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubAgentExecutionPolicyTest {
    private fun parent(cancellation: SubAgentCancellation = SubAgentCancellation()) = SubAgentContext(
        sessionId = "session-1",
        userId = "user-1",
        projectId = "project-1",
        grantedPermissions = listOf("calendar.read", "contacts.read"),
        allowedTools = listOf("calendar_read", "contacts_read"),
        remainingCloudTokenBudget = 1000,
        timeoutMs = 10_000,
        parentTaskId = "parent-task",
        parentTaskRunId = "parent-run",
        parentStepId = "parent-step",
        executionId = "parent-execution",
        cancellation = cancellation,
    )

    private val lineage = SubAgentLineage(
        parentTaskId = "parent-task",
        parentTaskRunId = "parent-run",
        parentStepId = "parent-step",
        spawnedByExecutionId = "parent-execution",
        childTaskId = "child-task",
        childTaskRunId = "child-run",
    )

    @Test
    fun childReceivesFullLineageAndOnlyIntersectionOfAuthorities() {
        val child = SubAgentDelegationPolicy.childContext(
            parent(), lineage,
            requestedTools = setOf("calendar_read", "unknown_tool"),
            requestedPermissions = setOf("calendar.read", "unknown.permission"),
            requestedTimeoutMs = 5_000,
            requestedTokenBudget = 400,
        )

        assertEquals("parent-task", child!!.parentTaskId)
        assertEquals("parent-run", child.parentTaskRunId)
        assertEquals("parent-step", child.parentStepId)
        assertEquals("parent-execution", child.spawnedByExecutionId)
        assertEquals("child-task", child.childTaskId)
        assertEquals("child-run", child.childTaskRunId)
        assertEquals(listOf("calendar_read"), child.allowedTools)
        assertEquals(listOf("calendar.read"), child.grantedPermissions)
        assertEquals(400, child.remainingCloudTokenBudget)
        assertEquals(5000, child.timeoutMs)
    }

    @Test
    fun cancelledParentCannotSpawnAndDepthIsBounded() {
        val cancellation = SubAgentCancellation().also { it.cancel() }
        assertNull(SubAgentDelegationPolicy.childContext(parent(cancellation), lineage))
        val atLimit = parent().copy(nestingDepth = SubAgentContext.MAX_NESTING_DEPTH)
        assertNull(SubAgentDelegationPolicy.childContext(atLimit, lineage))
    }

    @Test
    fun childUsesTighterBudgetAndSharedCancellationSignal() {
        val parent = parent()
        val child = SubAgentDelegationPolicy.childContext(
            parent, lineage,
            budget = SubAgentBudget(maxDepth = 3, maxConcurrentChildren = 1, timeoutMs = 1000, tokenBudget = 100),
            requestedTimeoutMs = -1,
            requestedTokenBudget = 500,
        )!!
        assertEquals(1000, child.timeoutMs)
        assertEquals(100, child.remainingCloudTokenBudget)
        child.cancellation.cancel()
        assertTrue(parent.cancellation.isCancelled())
        assertTrue(child.cancellation.isCancelled())
    }

    @Test
    fun concurrencyGateRejectsChildrenAboveConfiguredLimit() {
        val gate = SubAgentConcurrencyGate(1)
        assertTrue(gate.tryAcquire())
        assertTrue(!gate.tryAcquire())
        gate.release()
        assertTrue(gate.tryAcquire())
    }
}
