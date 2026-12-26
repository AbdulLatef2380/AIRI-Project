package com.airi.assistant.ai.agent.trace

import com.airi.assistant.domain.logging.LoggingService
import com.airi.assistant.execution.privacy.PrivacyGuard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Store behind the agent-log screen.
 *
 * The production chat path writes mapped executions through [recordChatExecution].
 * The imperative builder API remains available to producers that emit steps over time.
 */
class AgentTraceManager internal constructor() {

    companion object {
        const val DEFAULT_MAX_TRACES = 50
        /** The agent loop can run up to 16 steps, each with tool events. */
        const val MAX_STEPS = 48
        /** A trace never finalized within this window is treated as abandoned. */
        const val STALE_TRACE_MS = 10 * 60 * 1000L
        /** Minimum spacing between disk writes of running snapshots. */
        const val LIVE_PERSIST_INTERVAL_MS = 2_000L
        private const val MAX_ACTIVE_TRACES = 64

        // PrivacyGuard.redactForTrace clamps to 1_000 characters.
        const val INPUT_CHARS = 1_000
        const val STEP_OUTPUT_CHARS = 500
        const val RESULT_CHARS = 600

        val instance: AgentTraceManager by lazy { AgentTraceManager() }
    }

    private val _traces = MutableStateFlow<List<AgentTrace>>(emptyList())
    val traces: StateFlow<List<AgentTrace>> = _traces.asStateFlow()

    /** Finished traces retained; set through TraceRetention. */
    @Volatile var maxTraces: Int = DEFAULT_MAX_TRACES

    /** The most recently started trace (not merely the last one updated). */
    val latestTrace: AgentTrace? get() = _traces.value.maxByOrNull { it.timestamp }

    private val activeBuilders = ConcurrentHashMap<String, ActiveTrace>()

    /**
     * Account-wipe fence: anything that started before the last [clearAllTraces] belongs to deleted
     * data, so a late publish from a still-running execution can never bring it back.
     */
    @Volatile private var wipedBeforeMs = 0L

    /** Last finalized fingerprint per trace id, so re-recording identical content is not re-projected. */
    private val finalizedKeys = object : LinkedHashMap<String, String>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 256
    }

    /** Serializes snapshot writes so older snapshots never overwrite newer ones. */
    private val persistExecutor by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "agent-trace-store").apply { isDaemon = true } } }
    @Volatile private var store: AgentTraceStore? = null

    private class ActiveTrace(
        val base: AgentTrace,
        val startedAt: Long = System.currentTimeMillis(),
    ) {
        /** Last step added; staleness is judged by activity, not by start time (long runs are legitimate). */
        @Volatile var lastActivityAt: Long = startedAt
        // Guarded by `this`: addStep may be called from several dispatchers.
        val steps: MutableList<AgentStep> = mutableListOf()
        var dropped: Int = 0
    }

    /** Attaches durable storage and merges previously saved traces. */
    fun attachStore(newStore: AgentTraceStore) {
        store = newStore
        persistExecutor.execute {
            val saved = newStore.load()
            if (saved.isNotEmpty()) {
                _traces.update { current -> mergeTraces(saved.map(::redactTrace), current) }
                runCatching { onLoaded?.invoke(saved.map(::redactTrace)) }
            }
        }
    }

    fun startTrace(
        originalInput: String,
        executionId: String = "",
        sessionId: String = "",
        messageId: Long? = null,
        agentId: String = AgentTrace.DEFAULT_AGENT_ID,
        agentVersion: String = AgentTrace.DEFAULT_AGENT_VERSION,
    ): String {
        pruneStale()
        val traceId = UUID.randomUUID().toString()
        activeBuilders[traceId] = ActiveTrace(
            base = AgentTrace(
                id = traceId,
                originalInput = PrivacyGuard.redactForTrace(originalInput, INPUT_CHARS),
                executionId = executionId,
                sessionId = sessionId,
                messageId = messageId,
                agentId = agentId.trim().takeIf { it.isNotBlank() } ?: AgentTrace.DEFAULT_AGENT_ID,
                agentVersion = agentVersion.trim().takeIf { it.isNotBlank() } ?: AgentTrace.DEFAULT_AGENT_VERSION,
            )
        )
        return traceId
    }

    fun addStep(traceId: String, step: AgentStep) {
        val builder = activeBuilders[traceId] ?: return
        val redacted = redactStep(step)
        synchronized(builder) {
            if (builder.steps.size >= MAX_STEPS) {
                // Keep newest evidence: terminal failures and the final
                // recovery/completion step are more useful than old plan entries.
                builder.steps.removeAt(0)
                builder.dropped++
            }
            builder.steps.add(redacted)
        }
        builder.lastActivityAt = System.currentTimeMillis()
    }

    fun finalizeTrace(
        traceId: String,
        finalResult: String,
        success: Boolean,
        executionId: String = "",
        sessionId: String = "",
    ) {
        val builder = activeBuilders.remove(traceId) ?: return
        val (steps, dropped) = synchronized(builder) { builder.steps.toList() to builder.dropped }
        publish(
            builder.base.copy(
                steps = steps,
                finalResult = PrivacyGuard.redactForTrace(finalResult, RESULT_CHARS),
                success = success,
                executionId = executionId.ifBlank { builder.base.executionId },
                sessionId = sessionId.ifBlank { builder.base.sessionId },
                truncated = dropped > 0,
                droppedSteps = dropped,
            )
        )
    }

    /** Ends an in-flight trace that will never be finalized normally (cancel, exception). */
    fun cancelTrace(traceId: String, reason: String = "Cancelled") {
        finalizeTrace(traceId, reason, success = false)
    }

    /**
     * Records a finished chat execution built by [ChatExecutionTraceMapper].
     * A trace with the same id replaces the earlier one, so re-recording is safe.
     */
    fun recordChatExecution(trace: AgentTrace) {
        publish(redactTrace(trace))
    }

    /**
     * Publishes a snapshot of a running (or just-finished) execution. Unlike [recordChatExecution]
     * it never overwrites a final record already tied to a chat message, so a late live update
     * cannot erase the saved result. Snapshots still marked [AgentTrace.inProgress] are written to disk throttled (read back as interrupted after a restart) and kept in
     * memory; abandoned ones inactive for longer than [STALE_TRACE_MS] are dropped.
     */
    fun publishLive(trace: AgentTrace) {
        val safeTrace = redactTrace(trace)
        if (safeTrace.timestamp < wipedBeforeMs) return
        val cutoff = System.currentTimeMillis() - STALE_TRACE_MS
        var applied = false
        _traces.update { current ->
            val existing = current.firstOrNull { it.id == safeTrace.id }
            if (existing != null && !existing.inProgress && existing.messageId != null) {
                applied = false
                return@update current
            }
            if (existing != null && existing.inProgress && safeTrace.inProgress &&
                liveProgress(safeTrace) < liveProgress(existing)
            ) {
                // Flow collectors and event producers may complete out of order. A late snapshot
                // must never regress the visible lifecycle to an older sequence.
                applied = false
                return@update current
            }
            applied = true
            // "Stale" is judged by the last observed activity, not by the start time: a legitimately long
            // run (coding, durable tasks) must not be evicted and then flicker back at its next event.
            val kept = current.filterNot { it.id == safeTrace.id || (it.inProgress && lastActivityMs(it) < cutoff) }
            (kept + safeTrace).sortedBy { it.timestamp }.takeLast(maxTraces)
        }
        if (applied && safeTrace.inProgress) persistLiveSnapshot()
        if (applied && !safeTrace.inProgress) {
            persistSnapshot()
            // A finished live snapshot is a finished run: project it (Room, notification) exactly once,
            // even when the chat path never records a message-bound final record for it.
            notifyFinalized(safeTrace)
        }
    }

    /** Drops a live snapshot that never turned into a record; a finished trace with this id is kept. */
    fun removeLiveTrace(traceId: String) {
        _traces.update { current -> current.filterNot { it.id == traceId && it.inProgress } }
    }

    fun getTrace(traceId: String): AgentTrace? =
        _traces.value.find { it.id == traceId }

    /** Removes finished traces owned by one persisted chat message. */
    fun deleteForMessage(messageId: Long) {
        if (messageId <= 0L) return
        activeBuilders.entries.removeIf { it.value.base.messageId == messageId }
        // A live snapshot has no message id yet; it is tied to the message through its execution.
        val executionIds = _traces.value.filter { it.messageId == messageId }
            .map { it.executionId }.filter { it.isNotBlank() }.toSet()
        fun owned(trace: AgentTrace) =
            trace.messageId == messageId || (trace.messageId == null && trace.executionId in executionIds)
        val removed = _traces.value.filter(::owned)
        _traces.update { current -> current.filterNot(::owned) }
        store?.let { target -> persistExecutor.execute { target.deleteMatching { it.messageId == messageId } } }
        purge(removed.map { it.executionId }) { _, id, _ -> id == messageId }
        notifyRemoved(removed, TraceRemoval.SOME)
    }

    /** Removes one finished trace by id (the single-item delete in the log list). */
    fun deleteTrace(traceId: String) {
        if (traceId.isBlank()) return
        val removed = _traces.value.filter { it.id == traceId }
        _traces.update { current -> current.filterNot { it.id == traceId } }
        store?.let { target -> persistExecutor.execute { target.deleteMatching { it.id == traceId } } }
        purge(removed.map { it.executionId }) { _, _, id -> id == traceId }
        notifyRemoved(removed, TraceRemoval.SOME)
    }

    /** Removes finished traces owned by one chat session. */
    fun deleteForSession(sessionId: String) {
        val normalized = sessionId.trim()
        if (normalized.isBlank()) return
        activeBuilders.entries.removeIf { it.value.base.sessionId == normalized }
        val removed = _traces.value.filter { it.sessionId == normalized }
        _traces.update { current -> current.filterNot { it.sessionId == normalized } }
        store?.let { target -> persistExecutor.execute { target.deleteMatching { it.sessionId == normalized } } }
        purge(removed.map { it.executionId }) { session, _, _ -> session == normalized }
        notifyRemoved(removed, TraceRemoval.SOME)
    }

    /**
     * Clears finished traces only. Traces still running keep their builders, so
     * pressing "clear" mid-execution does not silently lose the active one.
     */
    fun clearTraces() {
        // Handed to the removal hook whole: it reads the in-progress members to keep their file snapshots.
        val all = _traces.value
        _traces.update { current -> current.filter { it.inProgress } }
        store?.let { target -> persistExecutor.execute { target.clear() } }
        purge(all.filterNot { it.inProgress }.map { it.executionId }) { _, _, _ -> true }
        notifyRemoved(all, TraceRemoval.CLEAR_LOGS)
    }

    /**
     * Irreversible local wipe used by account deletion. Unlike [clearTraces],
     * this also abandons active builders so a late callback cannot recreate
     * deleted trace data.
     */
    fun clearAllTraces() {
        wipedBeforeMs = System.currentTimeMillis()
        activeBuilders.clear()
        synchronized(finalizedKeys) { finalizedKeys.clear() }
        val removed = _traces.value
        _traces.value = emptyList()
        store?.let { target -> persistExecutor.execute { target.clear() } }
        purge(removed.map { it.executionId }) { _, _, _ -> true }
        // Targets and ratings can exist without any record; a wipe leaves nothing behind.
        runCatching { onWipe?.invoke() }
        notifyRemoved(removed, TraceRemoval.WIPE)
    }

    /**
     * Projection hook: called with every finalized (not in-progress) trace so read models such as
     * the Room run store are fed from this single source instead of a parallel channel.
     */
    @Volatile
    var onTraceFinalized: ((AgentTrace) -> Unit)? = null

    /**
     * Stores that outlive the retention cap register here. Unlike [onTracesRemoved] it also fires when
     * the deleted scope has no trace left in this log. Retention eviction never calls it.
     */
    @Volatile
    var onPurge: ((executionIds: Set<String>, matches: (sessionId: String, messageId: Long?, runId: String) -> Boolean) -> Unit)? = null

    /** Receives the saved traces once they are read from disk. */
    @Volatile
    var onLoaded: ((List<AgentTrace>) -> Unit)? = null

    @Volatile
    var onWipe: (() -> Unit)? = null

    private fun purge(executionIds: List<String>, matches: (String, Long?, String) -> Boolean) {
        runCatching { onPurge?.invoke(executionIds.filter { it.isNotBlank() }.toSet(), matches) }
            .onFailure { LoggingService.warn("AIRI_TRACE", "Trace purge projection failed cause=${it.javaClass.simpleName}") }
    }

    /** What a removal covered, so derived stores know how much of their own data to drop. */
    enum class TraceRemoval {
        /** Specific traces (one run, one message, one session). */
        SOME,
        /** "Clear logs": every trace in the log; a run still in progress keeps its file snapshots. */
        CLEAR_LOGS,
        /** Irreversible local wipe (account deletion): nothing derived may survive. */
        WIPE,
    }

    /**
     * Projection hook for removals: receives the traces a delete or clear just dropped, so the Room
     * run store and the file snapshots, which are derived from this store, are cleaned from the same
     * source instead of keeping copies of deleted runs.
     */
    @Volatile
    var onTracesRemoved: ((removed: List<AgentTrace>, kind: TraceRemoval) -> Unit)? = null

    private fun notifyRemoved(removed: List<AgentTrace>, kind: TraceRemoval) {
        if (removed.isEmpty() && kind == TraceRemoval.SOME) return
        runCatching { onTracesRemoved?.invoke(removed, kind) }
            .onFailure { LoggingService.warn("AIRI_TRACE", "Trace removal projection failed kind=$kind cause=${it.javaClass.simpleName}") }
    }

    /** Projects a finished trace once per distinct content; failures are logged, never swallowed silently. */
    private fun notifyFinalized(trace: AgentTrace) {
        if (trace.inProgress) return
        val key = "${trace.messageId}|${trace.terminalKind}|${trace.success}|${trace.steps.size}|${trace.finalResult.hashCode()}"
        val fresh = synchronized(finalizedKeys) {
            if (finalizedKeys[trace.id] == key) false else { finalizedKeys[trace.id] = key; true }
        }
        if (!fresh) return
        runCatching { onTraceFinalized?.invoke(trace) }
            .onFailure { LoggingService.warn("AIRI_TRACE", "Trace finalization projection failed cause=${it.javaClass.simpleName}") }
    }

    private fun lastActivityMs(trace: AgentTrace): Long =
        maxOf(trace.timestamp, trace.steps.maxOfOrNull { it.timestampMs } ?: 0L)

    private fun publish(trace: AgentTrace) {
        val safeTrace = redactTrace(trace)
        if (safeTrace.timestamp < wipedBeforeMs) return
        _traces.update { current ->
            (current.filterNot { it.id == safeTrace.id } + safeTrace).sortedBy { it.timestamp }.takeLast(maxTraces)
        }
        notifyFinalized(safeTrace)
        persistSnapshot()
    }

    /** Final privacy boundary shared by live bridges, final records, and durable stores. */
    private fun redactTrace(trace: AgentTrace): AgentTrace = trace.copy(
        // Distinct invalid ids stay distinct (no single "unknown" key that overwrites other traces).
        id = stableIdentifier(trace.id),
        originalInput = PrivacyGuard.redactForTrace(trace.originalInput, INPUT_CHARS),
        finalResult = PrivacyGuard.redactForTrace(trace.finalResult, RESULT_CHARS),
        traceId = stableIdentifier(trace.traceId),
        // Contract: blank means "unknown / not tied to one"; a blank id is never rewritten to a fake one.
        executionId = optionalIdentifier(trace.executionId),
        sessionId = optionalIdentifier(trace.sessionId),
        agentId = safeIdentifier(trace.agentId) ?: "unknown",
        agentVersion = safeIdentifier(trace.agentVersion) ?: "unknown",
        model = safeModelIdentifier(trace.model),
        provider = safeModelIdentifier(trace.provider),
        requestedModel = safeModelIdentifier(trace.requestedModel),
        requestedProvider = safeModelIdentifier(trace.requestedProvider),
        resolvedModel = safeModelIdentifier(trace.resolvedModel),
        resolvedProvider = safeModelIdentifier(trace.resolvedProvider),
        fallbackReason = trace.fallbackReason?.let { "Fallback details omitted" },
        steps = trace.steps.map { step ->
            if (step.type == AgentStepType.MODEL_TURN) {
                // Bounded identifiers/counters only; see ModelTurnSteps.redactedParams.
                step.copy(inputParams = ModelTurnSteps.redactedParams(step))
            } else step.copy(
                inputParams = TraceContentPolicy.redactParams(step.inputParams),
                outputSummary = if (step.outputSummary.isBlank()) "" else "Output omitted (${step.outputSummary.length} chars)",
                error = step.error?.let { omittedError(step.errorCode) },
                errorCode = safeIdentifier(step.errorCode),
                name = safeIdentifier(step.name) ?: "unknown",
                actionId = safeIdentifier(step.actionId),
                parentId = safeIdentifier(step.parentId),
            )
        },
        timeline = trace.timeline.map { event -> event.copy(
            executionId = optionalIdentifier(event.executionId),
            summary = "${event.kind.name} event",
            detail = null,
            actionId = safeIdentifier(event.actionId),
            errorCode = safeIdentifier(event.errorCode),
            sessionId = optionalIdentifier(event.sessionId),
            taskId = safeIdentifier(event.taskId), runId = safeIdentifier(event.runId),
            stepId = safeIdentifier(event.stepId), machineTag = safeIdentifier(event.machineTag),
            parentId = safeIdentifier(event.parentId),
            inputParams = TraceContentPolicy.redactParams(event.inputParams),
            outputSummary = event.outputSummary?.let { "Output omitted (${it.length} chars)" },
            provenance = safeIdentifier(event.provenance),
        ) },
    )

    private fun persistSnapshot() {
        val target = store ?: return
        // Read the flow when the write runs, not now: a snapshot captured earlier
        // could predate the startup merge in attachStore and erase saved traces.
        // Running snapshots are persisted too (see AgentTraceStore "interrupted"): a process death used to
        // erase every run that was in flight without leaving any evidence that it had started.
        persistExecutor.execute { target.save(_traces.value) }
    }

    @Volatile private var lastLivePersistMs = 0L

    /** Throttled persistence for running snapshots: at most one write per [LIVE_PERSIST_INTERVAL_MS]. */
    private fun persistLiveSnapshot() {
        val now = System.currentTimeMillis()
        if (now - lastLivePersistMs < LIVE_PERSIST_INTERVAL_MS) return
        lastLivePersistMs = now
        persistSnapshot()
    }

    private fun pruneStale() {
        val cutoff = System.currentTimeMillis() - STALE_TRACE_MS
        activeBuilders.entries.removeAll { it.value.lastActivityAt < cutoff }
        if (activeBuilders.size >= MAX_ACTIVE_TRACES) {
            activeBuilders.entries
                .sortedBy { it.value.lastActivityAt }
                .take(activeBuilders.size - MAX_ACTIVE_TRACES + 1)
                .forEach { activeBuilders.remove(it.key) }
        }
    }

    private fun redactStep(step: AgentStep): AgentStep =
        if (step.type == AgentStepType.MODEL_TURN) {
            step.copy(inputParams = ModelTurnSteps.redactedParams(step))
        } else step.copy(
            inputParams = TraceContentPolicy.redactParams(step.inputParams),
            outputSummary = if (step.outputSummary.isBlank()) "" else "Output omitted (${step.outputSummary.length} chars)",
            error = step.error?.let { omittedError(step.errorCode) },
        )

    private val SAFE_ID = Regex("[A-Za-z0-9_.:-]{1,80}")
    private val SAFE_MODEL_ID = Regex("[A-Za-z0-9_.:/-]{1,80}")

    private fun safeIdentifier(value: String?): String? = value?.trim()?.take(80)
        ?.takeIf { SAFE_ID.matches(it) }

    /** Provider and model ids may be "vendor/model" (OpenRouter and similar); nothing else may carry "/". */
    private fun safeModelIdentifier(value: String?): String? = value?.trim()?.take(80)
        ?.takeIf { SAFE_MODEL_ID.matches(it) && !it.contains("..") }

    /** Required identity: a valid id is kept, an invalid one gets a deterministic distinct id. */
    private fun stableIdentifier(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return "unknown"
        return safeIdentifier(trimmed) ?: "id-" + Integer.toHexString(trimmed.hashCode())
    }

    /** Optional correlation id: blank stays blank, an invalid one becomes "unknown". */
    private fun optionalIdentifier(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return ""
        return safeIdentifier(trimmed) ?: "unknown"
    }

    private fun omittedError(errorCode: String?): String =
        safeIdentifier(errorCode)?.let { "Error omitted (code=$it)" } ?: "Error omitted"

    private fun liveProgress(trace: AgentTrace): Long = trace.steps.maxOfOrNull { step ->
        step.sequence.takeIf { it > 0L } ?: step.stepIndex.toLong()
    } ?: 0L

    private fun mergeTraces(saved: List<AgentTrace>, live: List<AgentTrace>): List<AgentTrace> {
        val liveIds = live.map { it.id }.toSet()
        return (saved.filterNot { it.id in liveIds } + live)
            .sortedBy { it.timestamp }
            .takeLast(maxTraces)
    }
}
