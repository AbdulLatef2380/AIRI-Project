package com.airi.assistant.core

/** Explicit phases of one request/response, from admission to its single terminal outcome. */
enum class ResponsePhase(val terminal: Boolean = false) {
    QUEUED, PREPARING, MODEL_WAIT, STREAMING, TOOL_PENDING, TOOL_RUNNING, FINALIZING,
    COMPLETED(true), FAILED(true), CANCELLED(true),
    /** Failed after visible output had already reached the person. */
    PARTIAL(true),
}

data class ResponsePhaseChange(val phase: ResponsePhase, val atMs: Long)

/**
 * Derives the phases from events the runtime already records; it owns no execution state.
 * A terminal phase is final, and nothing moves a run back to [ResponsePhase.PREPARING].
 */
class ResponseLifecycle(
    private val maxExecutions: Int = 64,
    private val maxChanges: Int = 64,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Run { val changes = ArrayList<ResponsePhaseChange>(); var hasOutput = false }
    private val runs = LinkedHashMap<String, Run>()

    @Synchronized
    fun onTrace(executionId: String, kind: ExecutionTraceKind): ResponsePhase? {
        val run = run(executionId) ?: return null
        val next = when (kind) {
            ExecutionTraceKind.EXECUTION_STARTED, ExecutionTraceKind.PLAN_CREATED,
            ExecutionTraceKind.PLANNING -> ResponsePhase.PREPARING
            ExecutionTraceKind.NEXT_MODEL_REQUEST -> ResponsePhase.MODEL_WAIT
            ExecutionTraceKind.TOOL_REQUESTED, ExecutionTraceKind.TOOL_VALIDATED,
            ExecutionTraceKind.WAITING_FOR_APPROVAL, ExecutionTraceKind.APPROVAL_REQUESTED,
            ExecutionTraceKind.APPROVAL_WAITING -> ResponsePhase.TOOL_PENDING
            ExecutionTraceKind.TOOL_DISPATCHED, ExecutionTraceKind.TOOL_STARTED,
            ExecutionTraceKind.TOOL_OUTPUT -> ResponsePhase.TOOL_RUNNING
            ExecutionTraceKind.VERIFICATION_STARTED -> ResponsePhase.FINALIZING
            ExecutionTraceKind.COMPLETED -> ResponsePhase.COMPLETED
            ExecutionTraceKind.FAILED, ExecutionTraceKind.TIMED_OUT, ExecutionTraceKind.APPROVAL_TIMEOUT ->
                if (run.hasOutput) ResponsePhase.PARTIAL else ResponsePhase.FAILED
            ExecutionTraceKind.CANCELLED, ExecutionTraceKind.APPROVAL_CANCELLED -> ResponsePhase.CANCELLED
            else -> null
        } ?: return run.changes.lastOrNull()?.phase
        return move(run, next)
    }

    /** The model request left the device or started locally. */
    @Synchronized
    fun onModelRequest(executionId: String): ResponsePhase? = run(executionId)?.let { move(it, ResponsePhase.MODEL_WAIT) }

    /** Called per visible token; repeated calls are no-ops. */
    @Synchronized
    fun onVisibleOutput(executionId: String): ResponsePhase? {
        val run = run(executionId) ?: return null
        run.hasOutput = true
        return move(run, ResponsePhase.STREAMING)
    }

    @Synchronized
    fun history(executionId: String): List<ResponsePhaseChange> = runs[executionId]?.changes?.toList().orEmpty()

    @Synchronized
    fun clear() = runs.clear()

    private fun run(executionId: String): Run? {
        if (executionId.isBlank()) return null
        runs[executionId]?.let { return it }
        if (runs.size >= maxExecutions) runs.remove(runs.keys.first())
        return Run().also {
            it.changes += ResponsePhaseChange(ResponsePhase.QUEUED, clock())
            runs[executionId] = it
        }
    }

    private fun move(run: Run, next: ResponsePhase): ResponsePhase {
        val current = run.changes.last().phase
        if (current.terminal || current == next) return current
        if (next == ResponsePhase.PREPARING && current != ResponsePhase.QUEUED) return current
        // A long tool loop keeps the first entries and always records the outcome.
        if (run.changes.size >= maxChanges && !next.terminal) run.changes.removeAt(1)
        run.changes += ResponsePhaseChange(next, clock())
        return next
    }
}
