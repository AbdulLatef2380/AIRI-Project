package com.airi.assistant.agent.durable

/**
 * Ordered gate for the Phase 7 activation sequence.
 *
 * The ledger is deliberately in-memory and contains no task, user, project, or
 * free-text identifiers. Persisting rollout percentages and kill-switch state
 * remains the responsibility of TaskExecutionRollout.
 */
enum class Phase7ActivationStep {
    CANONICAL_IDENTITY,
    INTERNAL_EVENT_WRITER,
    PROJECTION_SHADOW,
    TRACE_INTEGRITY_CHECK,
    SAFE_TOOL_LOGGING,
    MODEL_TURN_LOGGING,
    GENUI_EVENT_JOURNAL,
    SIDE_EFFECT_ADMISSION,
    OUTBOX_RECONCILIATION,
    DURABLE_RECOVERY,
    EXTERNAL_RECONCILIATION,
    CONTINUE_TASK,
    DETAIL_SURFACE,
    REMOVE_COMPATIBILITY_WRITERS,
}

class Phase7ActivationPlan(
    completed: Set<Phase7ActivationStep> = emptySet(),
) {
    private val completedSteps = linkedSetOf<Phase7ActivationStep>().apply {
        for (step in Phase7ActivationStep.values()) {
            if (step !in completed) break
            add(step)
        }
    }

    /** Returns the next step that must be proven before a later step can open. */
    @Synchronized
    fun nextStep(): Phase7ActivationStep? = Phase7ActivationStep.values()
        .firstOrNull { it !in completedSteps }

    /** Marks exactly the next step complete. Skips and duplicate activations fail closed. */
    @Synchronized
    fun activate(step: Phase7ActivationStep): Boolean {
        if (step in completedSteps) return false
        if (nextStep() != step) return false
        completedSteps += step
        return true
    }

    @Synchronized
    fun isActive(step: Phase7ActivationStep): Boolean = step in completedSteps

    @Synchronized
    fun completed(): Set<Phase7ActivationStep> = completedSteps.toSet()

    @Synchronized
    fun isComplete(): Boolean = completedSteps.size == Phase7ActivationStep.values().size
}
