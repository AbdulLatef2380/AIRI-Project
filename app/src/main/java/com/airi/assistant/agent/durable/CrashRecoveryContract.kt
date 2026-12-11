package com.airi.assistant.agent.durable

/**
 * Durable checkpoints at which process death can leave execution between two writes.
 * The names are intentionally stable because they are used by fault-injection tests
 * and recovery evidence.
 */
enum class CrashPoint {
    BEFORE_TASK_COMMIT,
    AFTER_TASK_COMMIT_BEFORE_OUTBOX,
    AFTER_OUTBOX_BEFORE_WORK_MANAGER,
    AFTER_WORK_MANAGER_ENQUEUE_BEFORE_DISPATCH_MARK,
    AFTER_RUN_CLAIM,
    AFTER_STEP_CLAIM,
    BEFORE_TOOL_DISPATCH,
    AFTER_TOOL_DISPATCH_BEFORE_RESPONSE,
    AFTER_RESPONSE_BEFORE_RESULT_COMMIT,
    AFTER_RESULT_COMMIT_BEFORE_NEXT_STEP,
    DURING_APPROVAL_WAIT,
    DURING_EXTERNAL_POLLING,
    AFTER_EXTERNAL_CALLBACK_BEFORE_STATE_UPDATE,
    AFTER_TERMINAL_EVENT,
    AFTER_TERMINAL_FAILURE_EVENT,
    DURING_GENUI_PERSISTENCE,
    DURING_ARTIFACT_CREATION,
    AFTER_ARTIFACT_CREATION_BEFORE_VERIFICATION,
}

enum class RecoveryDisposition {
    UNKNOWN,
    UNREACHABLE_ATOMIC_BOUNDARY,
    PAUSED_SYSTEM,
    PAUSED_NETWORK,
    WAITING_EXTERNAL,
    MANUAL_RECONCILIATION_REQUIRED,
    SUCCEEDED,
    FAILED,
}

enum class RecoveryReplayAction {
    DISCARD_UNCOMMITTED_WORK,
    RETRY_OUTBOX_ONLY,
    RECONCILE_DURABLE_CLAIM,
    RESUME_FROM_COMMITTED_RESULT,
    RESUME_EXTERNAL_POLLING,
    RECONCILE_EXTERNAL_CALLBACK,
    NO_REPLAY,
    VALIDATE_GENUI_DOCUMENT,
    VERIFY_ARTIFACT,
}

data class CrashRecoveryExpectation(
    val persistedStatus: DurableTaskStatus?,
    val pauseReason: TaskPauseReason? = null,
    val disposition: RecoveryDisposition,
    val replayAction: RecoveryReplayAction,
) {
    /** Agent prompts and opaque tool calls are never replayed directly after a crash. */
    val safeForAutomaticAgentReplay: Boolean
        get() = false
}

/**
 * Single source of truth for crash-window semantics. A crash is not an error code:
 * it is a boundary that determines which durable evidence may be trusted.
 */
object CrashRecoveryContract {
    val allPoints: List<CrashPoint> = CrashPoint.entries.toList()

    fun expectation(point: CrashPoint): CrashRecoveryExpectation = when (point) {
        CrashPoint.BEFORE_TASK_COMMIT -> CrashRecoveryExpectation(
            persistedStatus = null,
            disposition = RecoveryDisposition.UNKNOWN,
            replayAction = RecoveryReplayAction.DISCARD_UNCOMMITTED_WORK,
        )
        // Task and schedule outbox are committed by one Room transaction. This
        // point is retained as an assertion against a misleading split-commit
        // model, not as a recoverable persisted state.
        CrashPoint.AFTER_TASK_COMMIT_BEFORE_OUTBOX -> CrashRecoveryExpectation(
            persistedStatus = null,
            disposition = RecoveryDisposition.UNREACHABLE_ATOMIC_BOUNDARY,
            replayAction = RecoveryReplayAction.NO_REPLAY,
        )
        CrashPoint.AFTER_OUTBOX_BEFORE_WORK_MANAGER,
        CrashPoint.AFTER_WORK_MANAGER_ENQUEUE_BEFORE_DISPATCH_MARK -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.PAUSED,
            pauseReason = TaskPauseReason.SYSTEM,
            disposition = RecoveryDisposition.PAUSED_SYSTEM,
            replayAction = RecoveryReplayAction.RETRY_OUTBOX_ONLY,
        )
        CrashPoint.AFTER_RUN_CLAIM,
        CrashPoint.AFTER_STEP_CLAIM,
        CrashPoint.BEFORE_TOOL_DISPATCH -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.PAUSED,
            pauseReason = TaskPauseReason.WORKER_INTERRUPTED,
            disposition = RecoveryDisposition.PAUSED_SYSTEM,
            replayAction = RecoveryReplayAction.RECONCILE_DURABLE_CLAIM,
        )
        CrashPoint.AFTER_TOOL_DISPATCH_BEFORE_RESPONSE,
        CrashPoint.AFTER_RESPONSE_BEFORE_RESULT_COMMIT -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.PAUSED,
            pauseReason = TaskPauseReason.WORKER_INTERRUPTED,
            disposition = RecoveryDisposition.MANUAL_RECONCILIATION_REQUIRED,
            replayAction = RecoveryReplayAction.RECONCILE_DURABLE_CLAIM,
        )
        CrashPoint.AFTER_RESULT_COMMIT_BEFORE_NEXT_STEP -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.PAUSED,
            pauseReason = TaskPauseReason.WORKER_INTERRUPTED,
            disposition = RecoveryDisposition.PAUSED_SYSTEM,
            replayAction = RecoveryReplayAction.RESUME_FROM_COMMITTED_RESULT,
        )
        CrashPoint.DURING_APPROVAL_WAIT -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.PAUSED,
            pauseReason = TaskPauseReason.APPROVAL,
            disposition = RecoveryDisposition.PAUSED_SYSTEM,
            replayAction = RecoveryReplayAction.NO_REPLAY,
        )
        CrashPoint.DURING_EXTERNAL_POLLING -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.WAITING_EXTERNAL,
            disposition = RecoveryDisposition.WAITING_EXTERNAL,
            replayAction = RecoveryReplayAction.RESUME_EXTERNAL_POLLING,
        )
        CrashPoint.AFTER_EXTERNAL_CALLBACK_BEFORE_STATE_UPDATE -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.WAITING_EXTERNAL,
            disposition = RecoveryDisposition.MANUAL_RECONCILIATION_REQUIRED,
            replayAction = RecoveryReplayAction.RECONCILE_EXTERNAL_CALLBACK,
        )
        CrashPoint.AFTER_TERMINAL_EVENT -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.COMPLETED,
            disposition = RecoveryDisposition.SUCCEEDED,
            replayAction = RecoveryReplayAction.NO_REPLAY,
        )
        CrashPoint.AFTER_TERMINAL_FAILURE_EVENT -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.FAILED,
            disposition = RecoveryDisposition.FAILED,
            replayAction = RecoveryReplayAction.NO_REPLAY,
        )
        CrashPoint.DURING_GENUI_PERSISTENCE -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.PAUSED,
            pauseReason = TaskPauseReason.SYSTEM,
            disposition = RecoveryDisposition.MANUAL_RECONCILIATION_REQUIRED,
            replayAction = RecoveryReplayAction.VALIDATE_GENUI_DOCUMENT,
        )
        CrashPoint.DURING_ARTIFACT_CREATION -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.PAUSED,
            pauseReason = TaskPauseReason.SYSTEM,
            disposition = RecoveryDisposition.MANUAL_RECONCILIATION_REQUIRED,
            replayAction = RecoveryReplayAction.VERIFY_ARTIFACT,
        )
        CrashPoint.AFTER_ARTIFACT_CREATION_BEFORE_VERIFICATION -> CrashRecoveryExpectation(
            persistedStatus = DurableTaskStatus.PAUSED,
            pauseReason = TaskPauseReason.SYSTEM,
            disposition = RecoveryDisposition.MANUAL_RECONCILIATION_REQUIRED,
            replayAction = RecoveryReplayAction.VERIFY_ARTIFACT,
        )
    }
}
