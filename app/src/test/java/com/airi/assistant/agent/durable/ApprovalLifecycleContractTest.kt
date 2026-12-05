package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalLifecycleContractTest {
    private fun task(): DurableTask = DurableTask(
        id = "task-approval-contract",
        title = "Approval contract",
        description = "test",
        agentId = "agent",
        input = "test",
    )

    private fun approval() = TaskApproval(
        id = "approval-1",
        action = "skill:calendar:create",
        description = "Create a calendar event",
        riskLevel = "HIGH",
        expiresAtMs = 10_000L,
        runId = "run-1",
        stepId = "step-1",
    )

    @Test
    fun projectionSeparatesPendingAuthorizationFromApprovalState() {
        val pending = task().requestApproval(approval())
        val projected = ApprovalUiProjection.from(pending, pending.approvals.single(), nowMs = 1_000L)

        assertEquals(ApprovalLifecycleState.PENDING_APPROVAL, projected.state)
        assertEquals(ApprovalLifecycleState.PENDING_APPROVAL, projected.authorizationState)
        assertEquals("skill:calendar:create", projected.scopeSummary)
        assertEquals("Create a calendar event", projected.expectedImpact)
    }

    @Test
    fun alternativeDecisionIsTerminalForExecutionButPreservesReplanState() {
        val pending = task().requestApproval(approval())
        val rejected = pending.decideApproval(
            approvalId = "approval-1",
            status = TaskApprovalStatus.DENIED,
            scope = ApprovalGrantScope.ONCE,
            reason = "Alternative planning requested: use a draft instead",
            nowMs = 2_000L,
        )
        val projected = ApprovalUiProjection.from(rejected, rejected.approvals.single(), nowMs = 2_000L)

        assertEquals(ApprovalLifecycleState.ALTERNATIVE_PLANNING, projected.state)
        assertTrue(projected.afterDecision.contains("replanned"))
        assertEquals(TaskApprovalStatus.DENIED, projected.approvalStatus)
    }

    @Test
    fun decisionRequestBoundsUntrustedNoteAndAlternative() {
        val request = ApprovalDecisionRequest(
            approvalId = "approval-1",
            decision = ApprovalDecisionRequest.Decision.ALTERNATIVE,
            note = "  user\nprovided\tcontext ".repeat(100),
            alternative = "  safer path\nwithout side effect ",
        )

        assertTrue(request.boundedNote().length <= 480)
        assertTrue(request.boundedAlternative()!!.length <= 480)
        assertEquals("safer path without side effect", request.boundedAlternative())
    }
}
