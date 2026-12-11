package com.airi.assistant.core

/** Where a record being mapped comes from; decides how hard identity is validated. */
enum class MappingOrigin {
    /** A live producer emitting now. Identity rules apply in full (STRICT when the flag is on). */
    LIVE,

    /** An already persisted legacy record. Missing identity is recorded as a gap, never invented. */
    LEGACY_RECORD,
}

sealed interface CanonicalMapping {
    data class Mapped(
        val event: CanonicalTaskEvent,
        val identity: IdentityResolution,
    ) : CanonicalMapping

    /** The record is not turned into a canonical event; nothing is guessed to make it fit. */
    data class Rejected(
        val sourceEventId: String?,
        val identityViolations: List<IdentityViolation>,
        val eventViolations: List<CanonicalEventViolation>,
    ) : CanonicalMapping
}

/**
 * Phase 1 §1.3 / §1.5. The only place that turns the legacy event shapes into [CanonicalTaskEvent]:
 *  - ExecutionTraceEvent  (live trace buffer, ExecutionTraceArchive)
 *  - AgentEvent           (AgentEventBus, the feed AgentRunStore persists)
 *  - AgentRunEventEntity  (see `AgentRunCanonicalAdapter` in data.run)
 *
 * Inputs must already be redacted: ExecutionStatusBus redacts before it appends, and this mapper only
 * truncates. It performs no I/O and has no side effect besides counting identity gaps.
 */
object CanonicalEventMapper {

    fun fromTraceEvent(
        event: ExecutionTraceEvent,
        origin: MappingOrigin = MappingOrigin.LIVE,
        recordedAtMs: Long = System.currentTimeMillis(),
        policy: IdentityPolicy = defaultPolicy(origin),
    ): CanonicalMapping = assemble(
        eventId = event.eventId,
        eventType = CanonicalEventType.fromTraceKind(event.kind),
        resolution = AgentExecutionIdentityResolver.fromTraceEvent(event, policy),
        executionId = event.executionId,
        stepId = event.stepId,
        messageId = event.messageId,
        actionId = event.actionId,
        toolName = event.toolName,
        parentId = event.parentId,
        occurredAt = event.timestampMs,
        sourceSequence = event.sequence,
        preview = event.outputSummary ?: event.detail ?: event.summary,
        source = CanonicalTaskEvent.SOURCE_EXECUTION_TRACE,
        origin = origin,
        recordedAtMs = recordedAtMs,
    )

    fun fromAgentEvent(
        event: AgentEvent,
        origin: MappingOrigin = MappingOrigin.LIVE,
        recordedAtMs: Long = System.currentTimeMillis(),
        policy: IdentityPolicy = defaultPolicy(origin),
    ): CanonicalMapping = assemble(
        eventId = event.eventId,
        eventType = eventTypeOf(event),
        resolution = AgentExecutionIdentityResolver.fromAgentEvent(event, policy),
        executionId = event.executionId,
        stepId = event.stepId,
        messageId = event.messageId,
        actionId = event.actionId,
        toolName = event.toolName,
        parentId = event.parentId,
        occurredAt = event.timestampMs,
        sourceSequence = event.sequence,
        preview = event.outputSummary ?: event.detail ?: event.title,
        source = CanonicalTaskEvent.SOURCE_AGENT_EVENT,
        origin = origin,
        recordedAtMs = recordedAtMs,
    )

    /** Exact lifecycle kind when the event kept it; otherwise the one compatibility contract decides. */
    fun eventTypeOf(event: AgentEvent): String {
        event.traceKind?.let { return CanonicalEventType.fromTraceKind(it) }
        return when (event.type) {
            AgentEvent.Type.MODEL_TURN -> CanonicalEventType.MODEL_TURN_RECORDED
            AgentEvent.Type.INTENT_RESOLVED -> CanonicalEventType.INTENT_RESOLVED
            AgentEvent.Type.TOOLS_EXPOSED -> CanonicalEventType.TOOLS_EXPOSED
            AgentEvent.Type.SKILL_LOADED -> CanonicalEventType.SKILL_LOADED
            else -> CanonicalEventType.fromTraceKind(TraceEventContract.traceKindFor(event.type, event.errorCode))
        }
    }

    /**
     * Live events are validated strictly only when `canonical_execution_identity` is on. Legacy
     * records are always read tolerantly: their aliases are reported as gaps, not rejected.
     */
    fun defaultPolicy(origin: MappingOrigin): IdentityPolicy =
        if (origin == MappingOrigin.LIVE && AgentFeatureFlags.isEnabled(AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY)) {
            IdentityPolicy.STRICT
        } else {
            IdentityPolicy.LEGACY_TOLERANT
        }

    internal fun assemble(
        eventId: String,
        eventType: String,
        resolution: IdentityResolution,
        executionId: String?,
        stepId: String?,
        messageId: Long?,
        actionId: String?,
        toolName: String? = null,
        parentId: String?,
        occurredAt: Long,
        sourceSequence: Long?,
        preview: String?,
        source: String,
        origin: MappingOrigin,
        recordedAtMs: Long,
        extraGaps: Set<IdentityGap> = emptySet(),
    ): CanonicalMapping {
        LegacyIdentityGaps.record(resolution.gaps + extraGaps)
        if (resolution is IdentityResolution.Rejected) {
            return CanonicalMapping.Rejected(eventId, resolution.violations, emptyList())
        }
        val identity = (resolution as? IdentityResolution.Resolved)?.identity
        val canonical = CanonicalTaskEvent(
            eventId = eventId,
            eventType = eventType,
            taskId = identity?.taskId,
            taskRunId = identity?.taskRunId,
            stepId = stepId?.takeIf { it.isNotBlank() },
            executionId = executionId?.takeIf { it.isNotBlank() },
            traceId = null,
            messageId = messageId?.takeIf { it > 0L },
            parentId = parentId?.takeIf { it.isNotBlank() },
            causationId = null,
            actionId = actionId?.takeIf { it.isNotBlank() },
            toolName = toolName?.takeIf { it.isNotBlank() },
            sequence = null,
            occurredAt = occurredAt.coerceAtLeast(0L),
            recordedAt = recordedAtMs.coerceAtLeast(0L),
            payloadRef = null,
            payloadPreview = preview?.takeIf { it.isNotBlank() }?.take(CanonicalTaskEvent.MAX_PAYLOAD_PREVIEW_CHARS),
            source = source,
            sourceSequence = sourceSequence,
        )
        val violations = canonical.validate(requireScopeFields = origin == MappingOrigin.LIVE)
        if (violations.isNotEmpty()) return CanonicalMapping.Rejected(eventId, emptyList(), violations)
        return CanonicalMapping.Mapped(canonical, resolution)
    }
}
