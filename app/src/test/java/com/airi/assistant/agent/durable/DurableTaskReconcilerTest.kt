package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DurableTaskReconcilerTest {
    private fun task() = DurableTask(
        id = "reconcile-task",
        title = "Continue a durable workflow",
        description = "test",
        agentId = "agent",
        input = "DO_NOT_REPLAY_THIS_ORIGINAL_PROMPT",
        plan = listOf(TaskPlanStep("step-1", "first"), TaskPlanStep("step-2", "second")),
    )

    @Test
    fun onlySelfDescribingCheckpointAtTheCurrentStepAllowsInterruptedContinuation() {
        val checkpoint = DurableExecutionCheckpointCodec.encode(
            DurableExecutionCheckpoint(
                schemaVersion = DurableExecutionCheckpointCodec.CURRENT_SCHEMA_VERSION,
                stepId = "step-1",
                safeToResume = true,
                continuationData = "cursor-after-committed-work",
            )
        )
        val interrupted = task().beginRun("run-1", "step-1", 10L)
            .updateStep("step-1", checkpointData = checkpoint, nowMs = 20L)
            .pauseAfterWorkerStop("process-death", 30L)

        val assessment = DurableTaskReconciler.assess(interrupted)
        assertEquals(DurableRecoveryDisposition.CONTINUE_FROM_CHECKPOINT, assessment.disposition)
        assertEquals("step-1", interrupted.resume("run-2", nowMs = 40L).currentStepId)
    }

    @Test
    fun opaqueProgressCheckpointAndUnsupportedSchemaRequireManualIntervention() {
        val opaque = task().beginRun("run-1", "step-1", 10L)
            .updateStep("step-1", checkpointData = "40% done", nowMs = 20L)
            .pauseAfterWorkerStop("process-death", 30L)
        assertEquals(DurableRecoveryDisposition.MANUAL_INTERVENTION, DurableTaskReconciler.assess(opaque).disposition)
        assertTrue(runCatching { opaque.resume("run-2", nowMs = 40L) }.isFailure)

        val unsupported = opaque.copy(checkpointSchemaVersion = 900)
        assertEquals(DurableRecoveryDisposition.MANUAL_INTERVENTION, DurableTaskReconciler.assess(unsupported).disposition)
    }

    @Test
    fun inFlightOrUnknownOperationCannotBeResumedOrReplayed() {
        val operation = DurableOperation(
            operationId = "side-effect-1",
            taskId = "reconcile-task",
            runId = "run-1",
            stepId = "step-1",
            actionId = "send-message",
            idempotencyKey = "reconcile-task:run-1:send-message",
            payloadSha256 = "payload-sha256",
            provider = "messaging",
            status = DurableOperationStatus.DISPATCHED,
        )
        val interrupted = task().beginRun("run-1", "step-1", 10L)
            .copy(operations = listOf(operation))
            .pauseAfterWorkerStop("process-death", 30L)
        val recovered = DurableTaskRecoveryCoordinator.plan(listOf(interrupted), 40L).interruptedTasks.single()

        assertEquals(DurableOperationStatus.UNKNOWN, recovered.operations.single().status)
        assertEquals(DurableRecoveryDisposition.UNKNOWN_SIDE_EFFECT, DurableTaskReconciler.assess(interrupted).disposition)
        assertFalse(DurableTaskRetryPolicy.mayReplayAgent(recovered))
        assertTrue(runCatching { recovered.resume("run-2", nowMs = 50L) }.isFailure)
    }

    @Test
    fun continuationInputUsesDurableHistoryAndNeverContainsOriginalPrompt() {
        val checkpoint = DurableExecutionCheckpointCodec.encode(
            DurableExecutionCheckpoint(1, "step-2", true, "resume-token")
        )
        val continuation = task().copy(
            currentStepId = "step-2",
            checkpointData = checkpoint,
            plan = listOf(
                TaskPlanStep("step-1", "first", status = TaskStepStatus.COMPLETED, toolSummary = "already applied"),
                TaskPlanStep("step-2", "second", status = TaskStepStatus.PENDING),
            ),
            runs = listOf(
                TaskRun("run-1", taskId = "reconcile-task", startedAtMs = 1L, status = TaskRunStatus.PAUSED)
            ),
            continuationInstruction = "continue verification",
        )
        val input = DurableTaskContinuationInput.build(continuation)

        assertFalse(input.contains("DO_NOT_REPLAY_THIS_ORIGINAL_PROMPT"))
        assertTrue(input.contains("already applied"))
        assertTrue(input.contains("resume-token"))
        assertTrue(input.contains("continue verification"))
    }
}
