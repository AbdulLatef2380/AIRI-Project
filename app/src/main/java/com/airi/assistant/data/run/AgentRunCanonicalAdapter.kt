package com.airi.assistant.data.run

import com.airi.assistant.core.AgentEvent
import com.airi.assistant.core.CanonicalEventMapper
import com.airi.assistant.core.CanonicalEventType
import com.airi.assistant.core.CanonicalMapping
import com.airi.assistant.core.CanonicalTaskEvent
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.IdentityGap
import com.airi.assistant.core.IdentityResolution
import com.airi.assistant.core.LegacyRunIdSemantics
import com.airi.assistant.core.MappingOrigin

/**
 * Phase 1 §1.2/§1.5. Explicit, read-only adapter from the legacy run tables to the canonical event.
 *
 * `AgentRunEntity.id` and `AgentRunEventEntity.runId` are the app-local trace header id
 * (see [LegacyRunIdSemantics.AGENT_RUN_TABLE_RUN_ID]); they are NOT a task run id and are never copied
 * into `taskRunId`. These tables have no taskId/taskRunId column at all, so every canonical event
 * produced here has no task scope, and each one is counted as a
 * [IdentityGap.LEGACY_RUN_ROW_WITHOUT_TASK_IDENTITY] instead of being given a made-up identity.
 */
object AgentRunCanonicalAdapter {

    /**
     * [run] is the owning header row. Without it the execution id is not recoverable (a header id is
     * `trace-<executionId>` only for live rows, never for AgentTrace-derived UUID rows), so it stays null.
     */
    fun toCanonical(
        row: AgentRunEventEntity,
        run: AgentRunEntity?,
        recordedAtMs: Long = System.currentTimeMillis(),
    ): CanonicalMapping {
        val executionId = run?.executionId?.takeIf { it.isNotBlank() }
        val gaps = buildSet {
            add(IdentityGap.LEGACY_RUN_ROW_WITHOUT_TASK_IDENTITY)
            if (executionId == null) add(IdentityGap.EXECUTION_ID_UNRECOVERABLE)
        }
        return CanonicalEventMapper.assemble(
            eventId = row.eventId,
            eventType = eventTypeOf(row.type),
            resolution = IdentityResolution.NoTaskScope(gaps),
            executionId = executionId,
            stepId = null,
            messageId = run?.messageId,
            actionId = row.actionId,
            parentId = row.parentId,
            occurredAt = row.timestampMs,
            sourceSequence = row.sequence,
            preview = row.outputPreview.ifBlank { row.inputPreview }.ifBlank { row.title },
            source = CanonicalTaskEvent.SOURCE_AGENT_RUN_EVENT,
            origin = MappingOrigin.LEGACY_RECORD,
            recordedAtMs = recordedAtMs,
        )
    }

    /**
     * `AgentRunEventEntity.type` is either an exact [ExecutionTraceKind] name (live rows), an
     * [AgentEvent.Type] name (live rows without an exact kind), or `AGENT_STEP_TYPE|KIND|KIND` for rows
     * rebuilt from an AgentTrace. Only the first two are exact; the third stays an explicit legacy type.
     */
    fun eventTypeOf(typeColumn: String): String {
        val head = typeColumn.substringBefore('|')
        ExecutionTraceKind.entries.firstOrNull { it.name == head }?.let { return CanonicalEventType.fromTraceKind(it) }
        return when (head) {
            AgentEvent.Type.MODEL_TURN.name -> CanonicalEventType.MODEL_TURN_RECORDED
            AgentEvent.Type.INTENT_RESOLVED.name -> CanonicalEventType.INTENT_RESOLVED
            AgentEvent.Type.TOOLS_EXPOSED.name -> CanonicalEventType.TOOLS_EXPOSED
            AgentEvent.Type.SKILL_LOADED.name -> CanonicalEventType.SKILL_LOADED
            else -> CanonicalEventType.legacy(head)
        }
    }

    /**
     * The execution a live header row belongs to, or null when the header id was not minted by
     * [AgentRunMapper.traceIdForExecution]. Provided for diagnostics; [toCanonical] deliberately
     * prefers the real `executionId` column over parsing an id.
     */
    fun executionIdOfLiveHeader(headerId: String): String? =
        headerId.takeIf { it.startsWith(LegacyRunIdSemantics.LIVE_HEADER_PREFIX) && it.length > LegacyRunIdSemantics.LIVE_HEADER_PREFIX.length }
            ?.removePrefix(LegacyRunIdSemantics.LIVE_HEADER_PREFIX)
}
