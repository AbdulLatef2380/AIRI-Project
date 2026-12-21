package com.airi.assistant.core

import com.airi.assistant.ai.agent.trace.ModelTurnRecord
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Canonical, redacted event contract for the agent timeline.
 * All projections (chat card, detail screen, activity summary and export) can consume this model.
 */
data class AgentEvent(
    val eventId: String,
    val executionId: String,
    val sessionId: String,
    val sequence: Long,
    val timestampMs: Long,
    val type: Type,
    val title: String,
    val detail: String? = null,
    val actionId: String? = null,
    val parentId: String? = null,
    val durationMs: Long? = null,
    val errorCode: String? = null,
    val machineTag: String? = null,
    val inputParams: Map<String, String> = emptyMap(),
    val outputSummary: String? = null,
    val provenance: String? = null,
    val toolName: String? = null,
    /** Exact lifecycle source; [type] is the coarse compatibility projection. */
    val traceKind: ExecutionTraceKind? = null,
    val taskId: String? = null,
    val runId: String? = null,
    val stepId: String? = null,
    val messageId: Long? = null,
    /** Explicit lifecycle status; when null the status is derived from [traceKind]. */
    val status: ExecutionTraceStatus? = null,
) {
    enum class Type {
        INTENT_RESOLVED,
        TOOLS_EXPOSED,
        MODEL_TURN,
        TOOL_CALL,
        TOOL_RESULT,
        SKILL_LOADED,
        PLAN_UPDATED,
        VERIFY,
        APPROVAL,
        FALLBACK,
        FINAL,
        LIFECYCLE,
    }

    companion object {
        fun fromTrace(event: ExecutionTraceEvent): AgentEvent = AgentEvent(
            eventId = event.eventId,
            executionId = event.executionId,
            sessionId = event.sessionId,
            taskId = event.taskId,
            runId = event.runId,
            stepId = event.stepId,
            messageId = event.messageId,
            sequence = event.sequence,
            timestampMs = event.timestampMs,
            type = TraceEventContract.agentTypeFor(event.kind),
            traceKind = event.kind,
            title = event.summary,
            detail = event.detail,
            actionId = event.actionId,
            parentId = event.parentId,
            durationMs = event.durationMs,
            errorCode = event.errorCode,
            machineTag = event.machineTag,
            inputParams = event.inputParams,
            outputSummary = event.outputSummary,
            provenance = event.provenance,
            toolName = event.toolName,
            status = event.status,
        )

        fun modelTurn(executionId: String, sessionId: String, record: ModelTurnRecord): AgentEvent = AgentEvent(
            eventId = "$executionId:model-turn:${record.turn}",
            executionId = executionId,
            sessionId = sessionId,
            sequence = record.turn.toLong(),
            timestampMs = record.timestampMs,
            type = Type.MODEL_TURN,
            title = "Model turn ${record.turn}",
            detail = "${record.providerId}/${record.modelId}; finish=${record.finishReason}",
            durationMs = record.durationMs,
        )
    }
}

/**
 * Two delivery paths with different guarantees.
 *
 * - [events] / [recent] are the bounded LIVE feed for the UI. It may drop the oldest event when a
 *   subscriber is slow, which is acceptable for rendering because durable history is kept elsewhere.
 * - [durableEvents] is the lossless intake for the canonical task log. A slow database writer used to
 *   make the live buffer overflow (DROP_OLDEST) so governing events never reached the writer; now every
 *   event is queued for the writer independently of the live buffer. The queue is bounded by
 *   [MAX_DURABLE_BACKLOG] only as a memory guard, and anything refused is counted in [droppedDurableCount]
 *   instead of disappearing silently.
 */
object AgentEventBus {
    private const val MAX_EVENTS = 512
    const val MAX_DURABLE_BACKLOG = 200_000
    private val _events = MutableSharedFlow<AgentEvent>(
        replay = 0,
        extraBufferCapacity = MAX_EVENTS,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<AgentEvent> = _events.asSharedFlow()
    private val _recent = MutableStateFlow<List<AgentEvent>>(emptyList())
    /** Bounded live snapshot for detail screens that subscribe after execution has started. */
    val recent: StateFlow<List<AgentEvent>> = _recent.asStateFlow()

    private val durable = Channel<AgentEvent>(Channel.UNLIMITED)
    private val pending = AtomicInteger(0)
    private val dropped = AtomicLong(0)

    /** Lossless, ordered feed for the single durable writer; collect it from exactly one place. */
    val durableEvents: Flow<AgentEvent> = durable.receiveAsFlow().onEach { pending.decrementAndGet() }

    /** Events accepted for durable persistence that the writer has not consumed yet. */
    val durableBacklog: Int get() = pending.get()

    /** Events refused by the memory guard. Anything above zero means canonical history has a gap. */
    val droppedDurableCount: Long get() = dropped.get()

    fun emit(event: AgentEvent) {
        _recent.update { current ->
            (current + event).takeLast(MAX_EVENTS)
        }
        enqueueDurable(event)
        _events.tryEmit(event)
    }

    private fun enqueueDurable(event: AgentEvent) {
        if (pending.incrementAndGet() > MAX_DURABLE_BACKLOG || durable.trySend(event).isFailure) {
            pending.decrementAndGet()
            dropped.incrementAndGet()
        }
    }

    fun snapshot(executionId: String): List<AgentEvent> =
        if (executionId.isBlank()) emptyList() else recent.value.filter { it.executionId == executionId }

    /** Clears the live snapshot only. Queued durable events are never discarded here. */
    fun clear() {
        _recent.value = emptyList()
    }

    /** Test-only: drops everything still queued for the durable writer and resets counters. */
    internal fun resetDurableQueueForTests() {
        while (durable.tryReceive().isSuccess) { /* discard */ }
        pending.set(0)
        dropped.set(0)
    }
}
