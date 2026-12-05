package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DurableTaskProductKernelTest {

    @Test
    fun runLifecycleKeepsProjectOwnershipAndStepHistory() {
        val createdAt = 1_000L
        val task = DurableTask(
            id = "task-1",
            projectId = "project-a",
            ownerId = "user-a",
            title = "Create report",
            description = "Use project files to create a report",
            agentId = "research",
            input = "Create a report",
            queuedAtMs = createdAt,
            plan = listOf(
                TaskPlanStep(id = "collect", title = "Collect sources"),
                TaskPlanStep(id = "write", title = "Write report")
            ),
            memoryScope = TaskScope.PROJECT,
            knowledgeScope = TaskScope.PROJECT,
            executionNode = "desktop-1"
        )

        val running = task.beginRun("run-1", "collect", nowMs = 2_000L)
            .updateStep(
                stepId = "collect",
                progressPercent = 40,
                progressMessage = "Collecting sources",
                checkpointData = "source-count=3",
                nowMs = 2_100L
            )
            .completeStep("collect", nowMs = 2_200L)
            .updateStep("write", progressPercent = 70, nowMs = 2_300L)
            .completeStep("write", nowMs = 2_400L)
            .complete("Report ready", nowMs = 2_500L)

        assertEquals("project-a", running.projectId)
        assertEquals("user-a", running.ownerId)
        assertEquals(TaskScope.PROJECT, running.memoryScope)
        assertEquals(TaskScope.PROJECT, running.knowledgeScope)
        assertEquals("desktop-1", running.executionNode)
        assertEquals("run-1", running.currentRunId)
        assertEquals("write", running.currentStepId)
        assertEquals(DurableTaskStatus.COMPLETED, running.status)
        assertEquals(TaskRunStatus.COMPLETED, running.runs.single().status)
        assertEquals(TaskStepStatus.COMPLETED, running.plan[0].status)
        assertEquals(TaskStepStatus.COMPLETED, running.plan[1].status)
        assertEquals(100, running.progressPercent)
        assertTrue(running.isTerminal)
    }

    @Test
    fun timelineRetainsRunAndStepEvidenceWithinBound() {
        var task = sampleTask().beginRun("run-replay", "collect", nowMs = 2_000L)
        repeat(405) { index ->
            task = task.appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.STEP_PROGRESS,
                    summary = "Progress $index",
                    runId = "run-replay",
                    stepId = "collect",
                    recordedAtMs = 2_001L + index
                )
            )
        }

        assertEquals(400, task.timeline.size)
        assertEquals("Progress 5", task.timeline.first().summary)
        assertEquals("run-replay", task.timeline.last().runId)
        assertEquals("collect", task.timeline.last().stepId)
    }

    @Test
    fun approvalDecisionRemainsBoundToTaskRunAndStep() {
        val approval = TaskApproval(
            id = "approval-1",
            action = "write_file",
            description = "Write the reviewed project file",
            riskLevel = "HIGH",
            requestedAtMs = 2_000L,
            expiresAtMs = 10_000L,
            runId = "run-approval",
            stepId = "collect"
        )
        val decided = sampleTask()
            .beginRun("run-approval", "collect", nowMs = 1_500L)
            .requestApproval(approval)
            .decideApproval(
                approvalId = "approval-1",
                status = TaskApprovalStatus.APPROVED,
                scope = ApprovalGrantScope.TASK,
                reason = "User reviewed the target",
                nowMs = 2_500L
            )

        assertEquals(listOf("approval-1"), decided.approvalIds)
        assertEquals(TaskApprovalStatus.APPROVED, decided.approvals.single().status)
        assertEquals(ApprovalGrantScope.TASK, decided.approvals.single().grantScope)
        assertEquals("run-approval", decided.approvals.single().runId)
        assertEquals("collect", decided.approvals.single().stepId)
    }

    @Test
    fun approvalContinuationPausesAndClaimsExactlyOneMatchingStep() {
        val approval = TaskApproval(
            id = "approval-resume",
            action = "github_create_issue",
            description = "Create GitHub issue",
            riskLevel = "HIGH",
            requestedAtMs = 2_000L,
            expiresAtMs = 10_000L,
            runId = "run-resume",
            stepId = "collect"
        )
        val continuation = ApprovalContinuation(
            id = "continuation-1",
            approvalId = approval.id,
            taskId = "task-sample",
            missionId = "task-sample",
            projectId = "project-a",
            runId = "run-resume",
            stepId = "collect",
            invocation = ResumableConnectorInvocation(
                connectorId = "github",
                action = "create_issue",
                text = "Document the approved change",
                params = mapOf("repo" to "org/repo", "body" to "Reviewed body"),
                idempotencyKey = "idempotency-1"
            ),
            expiresAtMs = 10_000L
        )

        val paused = sampleTask()
            .beginRun("run-resume", "collect", nowMs = 1_500L)
            .requestApproval(approval)
            .pauseForApproval(approval.id, continuation, nowMs = 2_100L)
            ?: throw AssertionError("Expected matching continuation to pause the task")

        assertEquals(DurableTaskStatus.PAUSED, paused.status)
        assertEquals(TaskRunStatus.PAUSED, paused.runs.single().status)
        assertEquals(TaskStepStatus.PAUSED, paused.plan.single().status)
        assertEquals(ApprovalContinuationStatus.PENDING, paused.approvalContinuations.single().status)
        assertTrue(MissionKernel.validate(MissionKernel.normalize(paused)) is MissionOwnershipValidation.Valid)

        val approved = paused.decideApproval(
            approvalId = approval.id,
            status = TaskApprovalStatus.APPROVED,
            scope = ApprovalGrantScope.ONCE,
            nowMs = 2_200L
        )
        val claimedPair = approved.claimApprovedContinuation(
            approval.id,
            resumedRunId = "run-resume-approved",
            nowMs = 2_300L
        )
            ?: throw AssertionError("Expected approved continuation to claim once")
        val resumed = claimedPair.first
        val claimed = claimedPair.second

        assertEquals(ApprovalContinuationStatus.CLAIMED, claimed.status)
        assertEquals("run-resume-approved", claimed.runId)
        assertEquals(DurableTaskStatus.RUNNING, resumed.status)
        assertEquals("run-resume", resumed.runs.first { it.id == "run-resume" }.id)
        assertEquals(TaskRunStatus.PAUSED, resumed.runs.first { it.id == "run-resume" }.status)
        assertEquals(TaskRunStatus.RUNNING, resumed.runs.first { it.id == "run-resume-approved" }.status)
        assertEquals("run-resume-approved", resumed.plan.single().runId)
        assertEquals(TaskStepStatus.RUNNING, resumed.plan.single().status)
        assertEquals(null, resumed.claimApprovedContinuation(approval.id, nowMs = 2_301L))
    }

    @Test
    fun connectorExecutionOwnershipRequiresExactMissionProjectRunAndStep() {
        val running = sampleTask().beginRun("run-secret", "collect", nowMs = 1_000L)

        assertTrue(
            MissionKernel.ownsConnectorExecution(
                task = running,
                missionId = "task-sample",
                projectId = "project-a",
                runId = "run-secret",
                stepId = "collect"
            )
        )
        assertFalse(MissionKernel.ownsConnectorExecution(running, "task-sample", "project-b", "run-secret", "collect"))
        assertFalse(MissionKernel.ownsConnectorExecution(running, "task-sample", "project-a", "run-other", "collect"))
        assertFalse(MissionKernel.ownsConnectorExecution(running, "task-sample", "project-a", "run-secret", "other-step"))
    }

    @Test
    fun artifactReferenceAttachesToTheRunningProjectStep() {
        val running = sampleTask()
            .beginRun("run-artifact", "collect", nowMs = 1_000L)
            .updateStep("collect", progressPercent = 20, nowMs = 1_100L)
            .linkArtifact("artifact-1", nowMs = 1_200L)

        assertEquals(listOf("artifact-1"), running.artifactIds)
        assertEquals(TaskStepStatus.RUNNING, running.plan.single().status)
        assertEquals("run-artifact", running.plan.single().runId)
        assertTrue(MissionKernel.validate(MissionKernel.normalize(running)) is MissionOwnershipValidation.Valid)
    }

    @Test
    fun continuationRejectsProjectMismatchAndSecretLikePayload() {
        val approval = TaskApproval(
            id = "approval-boundary",
            action = "github_create_issue",
            description = "Create GitHub issue",
            riskLevel = "HIGH",
            expiresAtMs = 10_000L,
            runId = "run-boundary",
            stepId = "collect"
        )
        val base = sampleTask().beginRun("run-boundary", "collect", nowMs = 1_000L).requestApproval(approval)
        val projectMismatch = ApprovalContinuation(
            approvalId = approval.id,
            projectId = "project-b",
            runId = "run-boundary",
            stepId = "collect",
            invocation = ResumableConnectorInvocation(
                connectorId = "github",
                action = "create_issue",
                idempotencyKey = "idempotency-project-mismatch"
            ),
            expiresAtMs = 10_000L
        )
        val secretPayload = projectMismatch.copy(
            projectId = "project-a",
            invocation = projectMismatch.invocation!!.copy(
                text = "Authorization: Bearer 12345678901234567890"
            )
        )

        assertEquals(null, base.pauseForApproval(approval.id, projectMismatch, nowMs = 2_000L))
        assertEquals(null, base.pauseForApproval(approval.id, secretPayload, nowMs = 2_000L))
    }

    @Test
    fun projectFileWriteContinuationPausesAndClaimsWithoutContentPayload() {
        val approval = TaskApproval(
            id = "approval-file-write",
            action = "project_file_write",
            description = "Apply reviewed file edit",
            riskLevel = "HIGH",
            expiresAtMs = 10_000L,
            runId = "run-file-write",
            stepId = "collect"
        )
        val continuation = ApprovalContinuation(
            id = "continuation-file-write",
            approvalId = approval.id,
            projectId = "project-a",
            runId = "run-file-write",
            stepId = "collect",
            projectFileWrite = ResumableProjectFileWrite(
                proposalId = "proposal-1",
                targetFileId = "file-1",
                baseContentHash = "a".repeat(64),
                candidateContentHash = "b".repeat(64),
                idempotencyKey = "file-edit-proposal-1"
            ),
            expiresAtMs = 10_000L
        )

        val paused = sampleTask()
            .beginRun("run-file-write", "collect", nowMs = 1_000L)
            .requestApproval(approval)
            .pauseForApproval(approval.id, continuation, nowMs = 2_000L)
            ?: throw AssertionError("Expected typed project-file write to pause the task")
        val approved = paused.decideApproval(
            approval.id,
            TaskApprovalStatus.APPROVED,
            ApprovalGrantScope.ONCE,
            nowMs = 2_100L
        )
        val claimed = approved.claimApprovedContinuation(
            approval.id,
            resumedRunId = "run-file-write-approved",
            nowMs = 2_200L
        )?.second
            ?: throw AssertionError("Expected typed project-file write to claim once")

        assertEquals(ApprovalContinuationStatus.CLAIMED, claimed.status)
        assertEquals("proposal-1", claimed.projectFileWrite?.proposalId)
        assertEquals(null, claimed.invocation)
        assertTrue(MissionKernel.validate(MissionKernel.normalize(approved)) is MissionOwnershipValidation.Valid)
    }

    @Test
    fun calendarCreateContinuationPausesAndClaimsWithoutPrivateEventPayload() {
        val approval = TaskApproval(
            id = "approval-calendar",
            action = "calendar_create",
            description = "Create one reviewed calendar event",
            riskLevel = "HIGH",
            expiresAtMs = 10_000L,
            runId = "run-calendar",
            stepId = "collect"
        )
        val continuation = ApprovalContinuation(
            id = "continuation-calendar",
            approvalId = approval.id,
            projectId = "project-a",
            runId = "run-calendar",
            stepId = "collect",
            calendarCreate = ResumableCalendarCreate(
                proposalId = "calendar-proposal-1",
                titleHash = "a".repeat(64),
                scheduleHash = "b".repeat(64),
                calendarPolicy = "PRIMARY_OR_FIRST",
                idempotencyKey = "calendar-calendar-proposal-1"
            ),
            expiresAtMs = 10_000L
        )

        val paused = sampleTask()
            .beginRun("run-calendar", "collect", nowMs = 1_000L)
            .requestApproval(approval)
            .pauseForApproval(approval.id, continuation, nowMs = 2_000L)
            ?: throw AssertionError("Expected typed calendar create to pause the task")
        val approved = paused.decideApproval(
            approval.id,
            TaskApprovalStatus.APPROVED,
            ApprovalGrantScope.ONCE,
            nowMs = 2_100L
        )
        val claimedPair = approved.claimApprovedContinuation(
            approval.id,
            resumedRunId = "run-calendar-approved",
            nowMs = 2_200L
        )
            ?: throw AssertionError("Expected typed calendar create to claim once")
        val resumed = claimedPair.first
        val claimed = claimedPair.second

        assertEquals(ApprovalContinuationStatus.CLAIMED, claimed.status)
        assertEquals("run-calendar-approved", claimed.runId)
        assertEquals("calendar-proposal-1", claimed.calendarCreate?.proposalId)
        assertEquals(null, claimed.invocation)
        assertEquals(null, claimed.projectFileWrite)
        assertFalse(claimed.toString().contains("Team retrospective"))
        assertTrue(MissionKernel.validate(MissionKernel.normalize(resumed)) is MissionOwnershipValidation.Valid)
        assertEquals(null, resumed.claimApprovedContinuation(approval.id, nowMs = 2_201L))
    }

    @Test
    fun hybridCalendarContinuationDescriptorFailsClosed() {
        val hybrid = ApprovalContinuation(
            approvalId = "approval-calendar-hybrid",
            projectId = "project-a",
            runId = "run-hybrid",
            stepId = "collect",
            calendarCreate = ResumableCalendarCreate(
                proposalId = "calendar-proposal-hybrid",
                titleHash = "a".repeat(64),
                scheduleHash = "b".repeat(64),
                calendarPolicy = "PRIMARY_OR_FIRST",
                idempotencyKey = "calendar-calendar-proposal-hybrid"
            ),
            projectFileWrite = ResumableProjectFileWrite(
                proposalId = "file-proposal-hybrid",
                targetFileId = "file-hybrid",
                baseContentHash = "c".repeat(64),
                candidateContentHash = "d".repeat(64),
                idempotencyKey = "file-hybrid"
            ),
            expiresAtMs = 10_000L
        )

        assertFalse(hybrid.isSafeToPersist())
    }

    @Test
    fun hybridContinuationDescriptorFailsClosed() {
        val hybrid = ApprovalContinuation(
            approvalId = "approval-hybrid",
            projectId = "project-a",
            runId = "run-hybrid",
            stepId = "collect",
            invocation = ResumableConnectorInvocation(
                connectorId = "github",
                action = "create_issue",
                idempotencyKey = "connector-hybrid"
            ),
            projectFileWrite = ResumableProjectFileWrite(
                proposalId = "proposal-hybrid",
                targetFileId = "file-hybrid",
                baseContentHash = "a".repeat(64),
                candidateContentHash = "b".repeat(64),
                idempotencyKey = "file-hybrid"
            ),
            calendarCreate = ResumableCalendarCreate(
                proposalId = "calendar-proposal-hybrid",
                titleHash = "c".repeat(64),
                scheduleHash = "d".repeat(64),
                calendarPolicy = "PRIMARY_OR_FIRST",
                idempotencyKey = "calendar-calendar-proposal-hybrid"
            ),
            expiresAtMs = 10_000L
        )

        assertFalse(hybrid.isSafeToPersist())
    }

    @Test
    fun deviceActionContinuationStoresOnlyHashesAndClaimsExactlyOnce() {
        val action = ResumableDeviceAction(
            toolName = "accessibility.click",
            packageName = "com.example.target",
            targetFingerprint = "a".repeat(64),
            argumentsHash = "b".repeat(64),
            idempotencyKey = "device-action-1"
        )
        val continuation = ApprovalContinuation(
            approvalId = "approval-device",
            taskId = "task-sample",
            missionId = "task-sample",
            projectId = "project-a",
            runId = "run-device",
            stepId = "collect",
            deviceAction = action,
            expiresAtMs = 10_000L
        )

        assertTrue(action.isSafeToPersist())
        assertTrue(continuation.isSafeToPersist())
        assertFalse(continuation.toString().contains("raw"))
        assertEquals(ApprovalContinuationStatus.CLAIMED, continuation.claim(2_000L)?.status)
        assertEquals(null, continuation.claim(10_000L))
        assertEquals(null, continuation.copy(status = ApprovalContinuationStatus.CLAIMED).claim(2_001L))
    }

    @Test
    fun deviceActionDescriptorRejectsRawArgumentsAndHybridPayloads() {
        val unsafe = ResumableDeviceAction(
            toolName = "accessibility.click",
            packageName = "com.example.target",
            targetFingerprint = "not-a-hash",
            argumentsHash = "b".repeat(64),
            idempotencyKey = "device-action-unsafe"
        )
        val hybrid = ApprovalContinuation(
            approvalId = "approval-device-hybrid",
            projectId = "project-a",
            runId = "run-device-hybrid",
            stepId = "collect",
            deviceAction = unsafe,
            calendarCreate = ResumableCalendarCreate(
                proposalId = "calendar-proposal-hybrid-device",
                titleHash = "a".repeat(64),
                scheduleHash = "b".repeat(64),
                calendarPolicy = "PRIMARY_OR_FIRST",
                idempotencyKey = "calendar-hybrid-device"
            ),
            expiresAtMs = 10_000L
        )

        assertFalse(unsafe.isSafeToPersist())
        assertFalse(hybrid.isSafeToPersist())
    }

    @Test
    fun approvalProjectionDerivesLifecycleFromDurableRecords() {
        val approval = TaskApproval(
            id = "approval-projection",
            action = "accessibility.click",
            description = "Click the reviewed target",
            riskLevel = "HIGH",
            expiresAtMs = 10_000L,
            runId = "run-projection",
            stepId = "collect",
        )
        val pending = sampleTask()
            .beginRun("run-projection", "collect", nowMs = 1_000L)
            .requestApproval(approval)
        val projection = ApprovalUiProjection.from(pending, approval, nowMs = 2_000L)

        assertEquals(ApprovalLifecycleState.PENDING_APPROVAL, projection.state)
        assertEquals(TaskApprovalStatus.PENDING, projection.approvalStatus)
        assertEquals("accessibility.click", projection.action)
    }

    @Test
    fun decisionRequestBoundsNotesAndAlternativesWithoutGrantingApproval() {
        val request = ApprovalDecisionRequest(
            approvalId = "approval-note",
            decision = ApprovalDecisionRequest.Decision.ALTERNATIVE,
            note = "  user note\n".repeat(400),
            alternative = "  use read-only mode\n",
        )

        assertTrue(request.boundedNote().length <= 480)
        assertEquals("use read-only mode", request.boundedAlternative())
        assertEquals(ApprovalDecisionRequest.Decision.ALTERNATIVE, request.decision)
    }

    @Test
    fun failedOrCancelledRunNeverRemainsActive() {
        val failed = sampleTask()
            .beginRun("run-fail", "collect", nowMs = 2_000L)
            .failStep("collect", "Network unavailable", nowMs = 2_100L)
            .fail("Network unavailable", nowMs = 2_200L)

        assertEquals(DurableTaskStatus.FAILED, failed.status)
        assertEquals(TaskRunStatus.FAILED, failed.runs.single().status)
        assertEquals(TaskStepStatus.FAILED, failed.plan.single().status)
        assertTrue(failed.canRetry)

        val cancelled = sampleTask()
            .beginRun("run-cancel", "collect", nowMs = 3_000L)
            .cancel(nowMs = 3_100L)

        assertEquals(DurableTaskStatus.CANCELLED, cancelled.status)
        assertEquals(TaskRunStatus.CANCELLED, cancelled.runs.single().status)
        assertFalse(cancelled.canRetry)
    }

    private fun sampleTask() = DurableTask(
        id = "task-sample",
        projectId = "project-a",
        ownerId = "user-a",
        title = "Collect sources",
        description = "Collect sources",
        agentId = "research",
        input = "Collect sources",
        plan = listOf(TaskPlanStep(id = "collect", title = "Collect sources"))
    )
}
