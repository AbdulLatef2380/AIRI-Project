package com.airi.assistant.agent.durable

/** The trusted producer class for a persisted task-bound UI action. */
enum class DurableUiActionSource { GENERATIVE_UI }

enum class DurableUiActionPhase { STAGED, CLAIMED, COMPLETED, FAILED }

/**
 * Minimal replay-prevention record. User-entered fields/prompt text are deliberately
 * excluded; this is an identity and lifecycle record, not a second payload store.
 */
data class DurableUiActionState(
    val sourceTaskId: String,
    val sourceRunId: String,
    /** Stable message identity; may be a Room Long rendered as text or a UUID. */
    val sourceMessageId: String,
    val sourceExecutionId: String,
    val actionId: String,
    val source: DurableUiActionSource,
    val schemaVersion: Int,
    val phase: DurableUiActionPhase,
    val executionTaskId: String? = null,
    val executionRunId: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/** Pure aggregate gate; persistence is applied by DurableTaskManager via taskStore. */
object DurableUiActionStateGate {
    const val SUPPORTED_SCHEMA_VERSION = 1
    private const val MAX_ACTION_STATES = 128

    fun stage(task: DurableTask, candidate: DurableUiActionState): DurableTask? {
        if (!validSource(task, candidate) || candidate.phase != DurableUiActionPhase.STAGED) return null
        val index = task.generativeUiActions.indexOfFirst {
            it.sourceMessageId == candidate.sourceMessageId && it.actionId == candidate.actionId
        }
        if (index >= 0) {
            // STAGED was never submitted and FAILED may be retried by another reviewed
            // tap. CLAIMED (in flight) and COMPLETED remain replay-protected.
            val current = task.generativeUiActions[index]
            val retryable = current.phase == DurableUiActionPhase.STAGED || current.phase == DurableUiActionPhase.FAILED
            if (!retryable || !sameIdentity(current, candidate)) return null
            return task.copy(generativeUiActions = task.generativeUiActions.toMutableList().apply { set(index, candidate) })
        }
        // Fail closed at capacity; evicting a tombstone would make a prior action replayable.
        if (task.generativeUiActions.size >= MAX_ACTION_STATES) return null
        return task.copy(generativeUiActions = task.generativeUiActions + candidate)
    }

    /**
     * After process death nobody is left to finish a CLAIMED action. Settles those whose
     * execution can be judged; [executionStatus] returning a waiting/paused status leaves
     * the action claimed. Returns null when nothing changes.
     */
    fun settleInterrupted(task: DurableTask, executionStatus: (String) -> DurableTaskStatus?): DurableTask? {
        var changed = false
        val settled = task.generativeUiActions.map { action ->
            if (action.phase != DurableUiActionPhase.CLAIMED) return@map action
            val phase = when (action.executionTaskId?.let(executionStatus)) {
                DurableTaskStatus.COMPLETED -> DurableUiActionPhase.COMPLETED
                DurableTaskStatus.FAILED, DurableTaskStatus.CANCELLED, DurableTaskStatus.RUNNING,
                DurableTaskStatus.PAUSED, null -> DurableUiActionPhase.FAILED
                else -> return@map action
            }
            changed = true
            action.copy(phase = phase, updatedAtMs = System.currentTimeMillis())
        }
        return if (changed) task.copy(generativeUiActions = settled) else null
    }

    fun transition(task: DurableTask, candidate: DurableUiActionState): DurableTask? {
        if (!validSource(task, candidate)) return null
        val index = task.generativeUiActions.indexOfFirst {
            it.sourceMessageId == candidate.sourceMessageId && it.actionId == candidate.actionId
        }
        if (index < 0) return null
        val current = task.generativeUiActions[index]
        if (!sameIdentity(current, candidate)) return null
        val allowed = when (candidate.phase) {
            DurableUiActionPhase.CLAIMED -> current.phase == DurableUiActionPhase.STAGED &&
                !candidate.executionTaskId.isNullOrBlank() && !candidate.executionRunId.isNullOrBlank()
            DurableUiActionPhase.COMPLETED, DurableUiActionPhase.FAILED ->
                current.phase == DurableUiActionPhase.CLAIMED &&
                    candidate.executionTaskId == current.executionTaskId &&
                    candidate.executionRunId == current.executionRunId
            DurableUiActionPhase.STAGED -> false
        }
        if (!allowed) return null
        return task.copy(generativeUiActions = task.generativeUiActions.toMutableList().apply { set(index, candidate) })
    }

    private fun validSource(task: DurableTask, action: DurableUiActionState): Boolean =
        action.sourceTaskId == task.id &&
            action.sourceRunId.isNotBlank() && task.runs.any { it.id == action.sourceRunId } &&
            action.sourceMessageId.isNotBlank() && action.sourceExecutionId.isNotBlank() &&
            action.actionId.isNotBlank() && action.source == DurableUiActionSource.GENERATIVE_UI &&
            action.schemaVersion == SUPPORTED_SCHEMA_VERSION

    private fun sameIdentity(a: DurableUiActionState, b: DurableUiActionState): Boolean =
        a.sourceTaskId == b.sourceTaskId && a.sourceRunId == b.sourceRunId &&
            a.sourceMessageId == b.sourceMessageId && a.sourceExecutionId == b.sourceExecutionId &&
            a.actionId == b.actionId && a.source == b.source && a.schemaVersion == b.schemaVersion
}
