package com.airi.assistant.agent.durable

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CrashRecoveryContractTest {
    @Test
    fun everyRequiredCrashPointHasAnExplicitTruthAndNoAgentReplay() {
        assertEquals(18, CrashRecoveryContract.allPoints.size)
        assertEquals(CrashPoint.entries.toSet(), CrashRecoveryContract.allPoints.toSet())

        CrashRecoveryContract.allPoints.forEach { point ->
            val expectation = CrashRecoveryContract.expectation(point)
            assertNotNull(expectation.disposition, point.name)
            assertNotNull(expectation.replayAction, point.name)
            assertFalse(expectation.safeForAutomaticAgentReplay, point.name)
        }
    }

    @Test
    fun commitAndDispatchWindowsRetryOnlyDurableOutbox() {
        listOf(
            CrashPoint.AFTER_OUTBOX_BEFORE_WORK_MANAGER,
            CrashPoint.AFTER_WORK_MANAGER_ENQUEUE_BEFORE_DISPATCH_MARK,
        ).forEach { point ->
            val result = CrashRecoveryContract.expectation(point)
            assertEquals(RecoveryDisposition.PAUSED_SYSTEM, result.disposition)
            assertEquals(DurableTaskStatus.PAUSED, result.persistedStatus)
            assertEquals(TaskPauseReason.SYSTEM, result.pauseReason)
            assertEquals(RecoveryReplayAction.RETRY_OUTBOX_ONLY, result.replayAction)
        }
        val impossibleSplitCommit = CrashRecoveryContract.expectation(CrashPoint.AFTER_TASK_COMMIT_BEFORE_OUTBOX)
        assertEquals(null, impossibleSplitCommit.persistedStatus)
        assertEquals(RecoveryDisposition.UNREACHABLE_ATOMIC_BOUNDARY, impossibleSplitCommit.disposition)
        assertEquals(RecoveryReplayAction.NO_REPLAY, impossibleSplitCommit.replayAction)
    }

    @Test
    fun claimedAndInFlightToolWindowsRequireReconciliation() {
        listOf(
            CrashPoint.AFTER_RUN_CLAIM,
            CrashPoint.AFTER_STEP_CLAIM,
            CrashPoint.BEFORE_TOOL_DISPATCH,
            CrashPoint.AFTER_TOOL_DISPATCH_BEFORE_RESPONSE,
            CrashPoint.AFTER_RESPONSE_BEFORE_RESULT_COMMIT,
        ).forEach { point ->
            val result = CrashRecoveryContract.expectation(point)
            assertEquals(DurableTaskStatus.PAUSED, result.persistedStatus)
            assertEquals(TaskPauseReason.WORKER_INTERRUPTED, result.pauseReason)
            assertTrue(
                result.replayAction == RecoveryReplayAction.RECONCILE_DURABLE_CLAIM ||
                    result.replayAction == RecoveryReplayAction.RECONCILE_EXTERNAL_CALLBACK,
                point.name,
            )
        }
        assertEquals(
            RecoveryDisposition.MANUAL_RECONCILIATION_REQUIRED,
            CrashRecoveryContract.expectation(CrashPoint.AFTER_TOOL_DISPATCH_BEFORE_RESPONSE).disposition,
        )
        assertEquals(
            RecoveryDisposition.MANUAL_RECONCILIATION_REQUIRED,
            CrashRecoveryContract.expectation(CrashPoint.AFTER_RESPONSE_BEFORE_RESULT_COMMIT).disposition,
        )
    }

    @Test
    fun waitsAndTerminalEventsRemainTruthfulAfterProcessDeath() {
        val approval = CrashRecoveryContract.expectation(CrashPoint.DURING_APPROVAL_WAIT)
        assertEquals(DurableTaskStatus.PAUSED, approval.persistedStatus)
        assertEquals(TaskPauseReason.APPROVAL, approval.pauseReason)

        val polling = CrashRecoveryContract.expectation(CrashPoint.DURING_EXTERNAL_POLLING)
        assertEquals(DurableTaskStatus.WAITING_EXTERNAL, polling.persistedStatus)
        assertEquals(RecoveryDisposition.WAITING_EXTERNAL, polling.disposition)
        assertEquals(RecoveryReplayAction.RESUME_EXTERNAL_POLLING, polling.replayAction)

        val callback = CrashRecoveryContract.expectation(CrashPoint.AFTER_EXTERNAL_CALLBACK_BEFORE_STATE_UPDATE)
        assertEquals(RecoveryDisposition.MANUAL_RECONCILIATION_REQUIRED, callback.disposition)
        assertEquals(RecoveryReplayAction.RECONCILE_EXTERNAL_CALLBACK, callback.replayAction)

        val terminal = CrashRecoveryContract.expectation(CrashPoint.AFTER_TERMINAL_EVENT)
        assertEquals(DurableTaskStatus.COMPLETED, terminal.persistedStatus)
        assertEquals(RecoveryDisposition.SUCCEEDED, terminal.disposition)
        assertEquals(RecoveryReplayAction.NO_REPLAY, terminal.replayAction)

        val terminalFailure = CrashRecoveryContract.expectation(CrashPoint.AFTER_TERMINAL_FAILURE_EVENT)
        assertEquals(DurableTaskStatus.FAILED, terminalFailure.persistedStatus)
        assertEquals(RecoveryDisposition.FAILED, terminalFailure.disposition)
        assertEquals(RecoveryReplayAction.NO_REPLAY, terminalFailure.replayAction)
    }

    @Test
    fun uncommittedGenUiDocumentAndArtifactsAreVerifiedBeforeAnyContinuation() {
        val genUi = CrashRecoveryContract.expectation(CrashPoint.DURING_GENUI_PERSISTENCE)
        assertEquals(RecoveryDisposition.MANUAL_RECONCILIATION_REQUIRED, genUi.disposition)
        assertEquals(RecoveryReplayAction.VALIDATE_GENUI_DOCUMENT, genUi.replayAction)
        assertEquals(DurableTaskStatus.PAUSED, genUi.persistedStatus)
        assertEquals(TaskPauseReason.SYSTEM, genUi.pauseReason)

        listOf(
            CrashPoint.DURING_ARTIFACT_CREATION,
            CrashPoint.AFTER_ARTIFACT_CREATION_BEFORE_VERIFICATION,
        ).forEach { point ->
            val result = CrashRecoveryContract.expectation(point)
            assertEquals(RecoveryDisposition.MANUAL_RECONCILIATION_REQUIRED, result.disposition)
            assertEquals(RecoveryReplayAction.VERIFY_ARTIFACT, result.replayAction)
            assertEquals(DurableTaskStatus.PAUSED, result.persistedStatus)
            assertEquals(TaskPauseReason.SYSTEM, result.pauseReason)
        }
    }

    @Test
    fun preCommitCrashDoesNotInventACommittedTask() {
        val result = CrashRecoveryContract.expectation(CrashPoint.BEFORE_TASK_COMMIT)
        assertEquals(null, result.persistedStatus)
        assertEquals(RecoveryDisposition.UNKNOWN, result.disposition)
        assertEquals(RecoveryReplayAction.DISCARD_UNCOMMITTED_WORK, result.replayAction)
    }
}
