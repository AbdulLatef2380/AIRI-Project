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
        if (task.generativeUiActions.any { it.sourceMessageId == candidate.sourceMessageId && it.actionId == candidate.actionId }) {
            return null
        }
        // Fail closed at capacity; evicting a tombstone would make a prior action replayable.
        if (task.generativeUiActions.size >= MAX_ACTION_STATES) return null
        return task.copy(generativeUiActions = task.generativeUiActions + candidate)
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
