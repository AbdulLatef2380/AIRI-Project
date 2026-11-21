package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Test

class TaskControlCommandTest {
    private fun pausedTask(
        pauseReason: TaskPauseReason = TaskPauseReason.NETWORK,
        approvalContinuations: List<ApprovalContinuation> = emptyList(),
        operations: List<DurableOperation> = emptyList(),
    ) = DurableTask(
        id = "task-1",
        title = "Task",
        description = "Task objective",
        agentId = "auto",
        input = "input",
        status = DurableTaskStatus.PAUSED,
        pauseReason = pauseReason,
        stateVersion = 12L,
        approvalContinuations = approvalContinuations,
        operations = operations,
    )

    @Test fun matchingVersionAcceptsResume() {
        val task = pausedTask()
        assertEquals(
            TaskControlDecision.Accepted,
            TaskControlCommandGate.decide(TaskControlCommand.Resume(task.id, 12L), task),
        )
    }

    @Test fun staleVersionRejectsEveryControlCommand() {
        val task = pausedTask()
        listOf(
            TaskControlCommand.Pause(task.id, 11L),
            TaskControlCommand.Resume(task.id, 11L),
            TaskControlCommand.Cancel(task.id, 11L),
        ).forEach { command ->
            assertEquals(
                TaskControlDecision.Rejected(TaskControlRejection.STALE_STATE_VERSION),
                TaskControlCommandGate.decide(command, task),
            )
        }
    }

    @Test fun resumeIsRejectedWhileApprovalIsPending() {
        val task = pausedTask(
            pauseReason = TaskPauseReason.APPROVAL,
            approvalContinuations = listOf(
                ApprovalContinuation(
                    approvalId = "approval-1",
                    taskId = "task-1",
                    runId = "run-1",
                    stepId = "step-1",
                    expiresAtMs = Long.MAX_VALUE,
                    status = ApprovalContinuationStatus.PENDING,
                ),
            ),
        )
        assertEquals(
            TaskControlDecision.Rejected(TaskControlRejection.APPROVAL_MUST_BE_RESOLVED),
            TaskControlCommandGate.decide(TaskControlCommand.Resume(task.id, 12L), task),
        )
    }

    @Test fun resumeIsRejectedWhenSideEffectOutcomeIsAmbiguous() {
        val task = pausedTask(
            operations = listOf(
                DurableOperation(
                    operationId = "operation-1",
                    taskId = "task-1",
                    runId = "run-1",
                    stepId = "step-1",
                    actionId = "action-1",
                    idempotencyKey = "key-1",
                    payloadSha256 = "hash",
                    provider = "connector",
                    status = DurableOperationStatus.UNKNOWN,
                ),
            ),
        )
        assertEquals(
            TaskControlDecision.Rejected(TaskControlRejection.AMBIGUOUS_SIDE_EFFECT),
            TaskControlCommandGate.decide(TaskControlCommand.Resume(task.id, 12L), task),
        )
    }

    @Test fun pauseIsAcceptedOnlyForRunningTask() {
        val paused = pausedTask()
        val running = paused.copy(status = DurableTaskStatus.RUNNING, pauseReason = null)
        assertEquals(
            TaskControlDecision.Accepted,
            TaskControlCommandGate.decide(TaskControlCommand.Pause(running.id, 12L), running),
        )
        assertEquals(
            TaskControlDecision.Rejected(TaskControlRejection.INVALID_TRANSITION),
            TaskControlCommandGate.decide(TaskControlCommand.Pause(paused.id, 12L), paused),
        )
    }
}
