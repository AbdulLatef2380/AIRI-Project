package com.airi.assistant.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser

sealed interface CanonicalDecodeResult {
    /** [upgradedFromVersion] is non-null when the stored record was older than the current schema. */
    data class Decoded(val event: CanonicalTaskEvent, val upgradedFromVersion: Int?) : CanonicalDecodeResult

    /** Parsed, but breaks a contract rule. Returned for diagnostics; callers must not store it. */
    data class Invalid(val event: CanonicalTaskEvent, val violations: List<CanonicalEventViolation>) : CanonicalDecodeResult

    /** Written by a newer app. It is left untouched and unread rather than guessed at. */
    data class UnsupportedVersion(val version: Int) : CanonicalDecodeResult

    data class Corrupt(val reason: String) : CanonicalDecodeResult
}

/**
 * Phase 1 §1.5. Versioned JSON codec for [CanonicalTaskEvent].
 *
 *  - Every record carries `schemaVersion`; a record without one is [CanonicalDecodeResult.Corrupt].
 *  - Unknown fields are ignored, so a newer additive field never breaks an older reader of the same version.
 *  - A newer version is [CanonicalDecodeResult.UnsupportedVersion]; nothing is rewritten or dropped here.
 *  - Legacy (pre-canonical) records are not parsed by this class: callers read them with their own codec
 *    (ExecutionTraceArchive, AgentRunDao) and convert through [CanonicalEventMapper] with
 *    [MappingOrigin.LEGACY_RECORD], so old data keeps its original values.
 */
object CanonicalTaskEventCodec {

    fun encode(event: CanonicalTaskEvent): String {
        val json = JsonObject()
        json.addProperty(F_SCHEMA_VERSION, event.schemaVersion)
        json.addProperty(F_EVENT_ID, event.eventId)
        json.addProperty(F_EVENT_TYPE, event.eventType)
        event.taskId?.let { json.addProperty(F_TASK_ID, it) }
        event.taskRunId?.let { json.addProperty(F_TASK_RUN_ID, it) }
        event.stepId?.let { json.addProperty(F_STEP_ID, it) }
        event.executionId?.let { json.addProperty(F_EXECUTION_ID, it) }
        event.traceId?.let { json.addProperty(F_TRACE_ID, it) }
        event.messageId?.let { json.addProperty(F_MESSAGE_ID, it) }
        event.parentId?.let { json.addProperty(F_PARENT_ID, it) }
        event.causationId?.let { json.addProperty(F_CAUSATION_ID, it) }
        event.actionId?.let { json.addProperty(F_ACTION_ID, it) }
        event.sequence?.let { json.addProperty(F_SEQUENCE, it) }
        json.addProperty(F_OCCURRED_AT, event.occurredAt)
        json.addProperty(F_RECORDED_AT, event.recordedAt)
        event.payloadRef?.let { json.addProperty(F_PAYLOAD_REF, it) }
        event.payloadPreview?.let { json.addProperty(F_PAYLOAD_PREVIEW, it) }
        json.addProperty(F_SOURCE, event.source)
        event.sourceSequence?.let { json.addProperty(F_SOURCE_SEQUENCE, it) }
        return json.toString()
    }

    fun decode(text: String): CanonicalDecodeResult {
        val json = try {
            val element = JsonParser.parseString(text)
            if (!element.isJsonObject) return CanonicalDecodeResult.Corrupt("not a JSON object")
            element.asJsonObject
        } catch (_: RuntimeException) {
            return CanonicalDecodeResult.Corrupt("unparseable JSON")
        }
        return try {
            val version = json.intOrNull(F_SCHEMA_VERSION) ?: return CanonicalDecodeResult.Corrupt("missing schemaVersion")
            if (version > CanonicalTaskEvent.CURRENT_SCHEMA_VERSION) return CanonicalDecodeResult.UnsupportedVersion(version)
            if (version < CanonicalTaskEvent.MIN_READABLE_SCHEMA_VERSION) return CanonicalDecodeResult.Corrupt("schemaVersion $version is not readable")
            val event = CanonicalTaskEvent(
                eventId = json.stringOrNull(F_EVENT_ID) ?: return CanonicalDecodeResult.Corrupt("missing eventId"),
                schemaVersion = version,
                eventType = json.stringOrNull(F_EVENT_TYPE) ?: return CanonicalDecodeResult.Corrupt("missing eventType"),
                taskId = json.stringOrNull(F_TASK_ID),
                taskRunId = json.stringOrNull(F_TASK_RUN_ID),
                stepId = json.stringOrNull(F_STEP_ID),
                executionId = json.stringOrNull(F_EXECUTION_ID),
                traceId = json.stringOrNull(F_TRACE_ID),
                messageId = json.longOrNull(F_MESSAGE_ID),
                parentId = json.stringOrNull(F_PARENT_ID),
                causationId = json.stringOrNull(F_CAUSATION_ID),
                actionId = json.stringOrNull(F_ACTION_ID),
                sequence = json.longOrNull(F_SEQUENCE),
                occurredAt = json.longOrNull(F_OCCURRED_AT) ?: return CanonicalDecodeResult.Corrupt("missing occurredAt"),
                recordedAt = json.longOrNull(F_RECORDED_AT) ?: return CanonicalDecodeResult.Corrupt("missing recordedAt"),
                payloadRef = json.stringOrNull(F_PAYLOAD_REF),
                payloadPreview = json.stringOrNull(F_PAYLOAD_PREVIEW),
                source = json.stringOrNull(F_SOURCE) ?: CanonicalTaskEvent.SOURCE_UNSPECIFIED,
                sourceSequence = json.longOrNull(F_SOURCE_SEQUENCE),
            )
            // A stored record is checked structurally; the scope-field rules only bind live writers.
            val violations = event.validate(requireScopeFields = false)
            if (violations.isEmpty()) {
                CanonicalDecodeResult.Decoded(
                    event = event,
                    upgradedFromVersion = version.takeIf { it < CanonicalTaskEvent.CURRENT_SCHEMA_VERSION },
                )
            } else {
                CanonicalDecodeResult.Invalid(event, violations)
            }
        } catch (_: RuntimeException) {
            CanonicalDecodeResult.Corrupt("field has the wrong type")
        }
    }

    private fun JsonObject.stringOrNull(name: String): String? {
        val value = get(name)
        return if (value == null || value.isJsonNull) null else value.asString
    }

    private fun JsonObject.longOrNull(name: String): Long? {
        val value = get(name)
        return if (value == null || value.isJsonNull) null else value.asLong
    }

    private fun JsonObject.intOrNull(name: String): Int? {
        val value = get(name)
        return if (value == null || value.isJsonNull) null else value.asInt
    }

    private const val F_SCHEMA_VERSION = "schemaVersion"
    private const val F_EVENT_ID = "eventId"
    private const val F_EVENT_TYPE = "eventType"
    private const val F_TASK_ID = "taskId"
    private const val F_TASK_RUN_ID = "taskRunId"
    private const val F_STEP_ID = "stepId"
    private const val F_EXECUTION_ID = "executionId"
    private const val F_TRACE_ID = "traceId"
    private const val F_MESSAGE_ID = "messageId"
    private const val F_PARENT_ID = "parentId"
    private const val F_CAUSATION_ID = "causationId"
    private const val F_ACTION_ID = "actionId"
    private const val F_SEQUENCE = "sequence"
    private const val F_OCCURRED_AT = "occurredAt"
    private const val F_RECORDED_AT = "recordedAt"
    private const val F_PAYLOAD_REF = "payloadRef"
    private const val F_PAYLOAD_PREVIEW = "payloadPreview"
    private const val F_SOURCE = "source"
    private const val F_SOURCE_SEQUENCE = "sourceSequence"
}
