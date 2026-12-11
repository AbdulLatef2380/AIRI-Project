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

    @Test
    fun staleTaskVersionCannotClaimApprovedContinuation() {
        val running = DurableTask(
            id = "task-stale-approval", title = "Stale approval", description = "test",
            agentId = "agent", input = "test",
            plan = listOf(TaskPlanStep(id = "step-1", title = "write")), stateVersion = 1L,
        ).beginRun("run-1", "step-1", nowMs = 1_000L)
        val approval = TaskApproval(
            id = "approval-1", taskId = running.id, action = "write_file", actionId = "write_file",
            description = "Write a file", riskLevel = "HIGH", expiresAtMs = 10_000L,
            runId = "run-1", taskRunId = "run-1", stepId = "step-1",
            status = TaskApprovalStatus.APPROVED, stateVersion = 1L,
        )
        val continuation = ApprovalContinuation(
            approvalId = approval.id, taskId = running.id, runId = "run-1", taskRunId = "run-1",
            stepId = "step-1", expiresAtMs = 10_000L, stateVersion = 1L,
            invocation = ResumableConnectorInvocation("fake", "write", idempotencyKey = "approval-key"),
        )
        val stale = running.copy(
            status = DurableTaskStatus.PAUSED, pauseReason = TaskPauseReason.APPROVAL,
            approvals = listOf(approval), approvalContinuations = listOf(continuation), stateVersion = 2L,
        )

        assertEquals(null, stale.claimApprovedContinuation("approval-1", nowMs = 2_000L))
    }

    @Test
    fun claimedContinuationRejectsDuplicateCallback() {
        val task = DurableTask(
            id = "task-duplicate-callback", title = "Duplicate callback", description = "test",
            agentId = "agent", input = "test",
            plan = listOf(TaskPlanStep(id = "step-1", title = "write")), stateVersion = 1L,
        ).beginRun("run-1", "step-1", nowMs = 1_000L)
        val approval = TaskApproval(
            id = "approval-1", taskId = task.id, action = "write", actionId = "write",
            description = "Write", riskLevel = "HIGH", expiresAtMs = 10_000L,
            runId = "run-1", taskRunId = "run-1", stepId = "step-1",
            status = TaskApprovalStatus.PENDING, stateVersion = 1L,
        )
        val continuation = ApprovalContinuation(
            approvalId = approval.id, taskId = task.id, missionId = task.id,
            runId = "run-1", taskRunId = "run-1",
            stepId = "step-1", expiresAtMs = 10_000L, stateVersion = 1L,
            invocation = ResumableConnectorInvocation("fake", "write", idempotencyKey = "key-1"),
        )
        val paused = task.requestApproval(approval)
            .pauseForApproval("approval-1", continuation, nowMs = 1_500L)
            ?: error("valid approval continuation must pause")
        val approved = paused.decideApproval(
            "approval-1", TaskApprovalStatus.APPROVED, ApprovalGrantScope.ONCE, nowMs = 1_700L,
        )
        val claimed = approved.claimApprovedContinuation("approval-1", resumedRunId = "run-2", nowMs = 2_000L)

        assertTrue(claimed != null)
        assertEquals(null, claimed!!.first.claimApprovedContinuation("approval-1", nowMs = 2_001L))
    }
}
