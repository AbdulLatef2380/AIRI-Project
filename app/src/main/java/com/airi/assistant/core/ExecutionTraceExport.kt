package com.airi.assistant.core

import com.airi.assistant.execution.privacy.PrivacyGuard
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Produces a bounded investigation artifact from canonical trace events.
 * Prompts, raw tool payloads and secrets are never copied into the export.
 */
object ExecutionTraceExport {
    const val SCHEMA_VERSION = 1
    const val MAX_EVENTS = 1_000
    const val MAX_EXPORT_CHARS = 512_000

    fun toJson(
        events: List<ExecutionTraceEvent>,
        metadata: Map<String, String> = emptyMap(),
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val selected = events.asSequence()
            .distinctBy { it.eventId }
            .sortedWith(compareBy<ExecutionTraceEvent> { it.timestampMs }.thenBy { it.sequence })
            .take(MAX_EVENTS)
            .toList()
        val safeMetadata = metadata.entries
            .take(32)
            .associate { it.key.take(80) to PrivacyGuard.redactTraceField(it.key, it.value.take(240)) }
        val eventJson = JSONArray().also { array -> selected.forEach { array.put(toJson(it)) } }
        val body = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAtMs", exportedAtMs)
            put("metadata", JSONObject(safeMetadata))
            put("events", eventJson)
            put("eventCount", selected.size)
        }
        val canonical = body.toString().take(MAX_EXPORT_CHARS)
        return JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAtMs", exportedAtMs)
            put("metadata", JSONObject(safeMetadata))
            put("events", eventJson)
            put("eventCount", selected.size)
            put("truncated", body.toString().length > MAX_EXPORT_CHARS)
            put("sha256", sha256(canonical))
        }.toString()
    }

    private fun toJson(event: ExecutionTraceEvent): JSONObject = JSONObject().apply {
        put("executionId", safe(event.executionId, 120))
        put("sequence", event.sequence)
        put("timestampMs", event.timestampMs)
        put("kind", event.kind.name)
        put("status", event.status.name)
        put("summary", PrivacyGuard.redactForStorage(event.summary, 240))
        event.detail?.let { put("detail", PrivacyGuard.redactForStorage(it, 500)) }
        event.actionId?.let { put("actionId", safe(it, 120)) }
        event.toolName?.let { put("toolName", safe(it, 120)) }
        event.durationMs?.let { put("durationMs", it.coerceIn(0L, 86_400_000L)) }
        event.errorCode?.let { put("errorCode", safe(it, 120)) }
        put("sessionId", safe(event.sessionId, 120))
        event.taskId?.let { put("taskId", safe(it, 120)) }
        event.runId?.let { put("runId", safe(it, 120)) }
        event.stepId?.let { put("stepId", safe(it, 120)) }
        event.messageId?.let { put("messageId", it) }
        event.machineTag?.let { put("machineTag", safe(it, 120)) }
        event.parentId?.let { put("parentId", safe(it, 120)) }
        put("inputParams", JSONObject(event.inputParams.take(32).mapValues { (key, value) ->
            PrivacyGuard.redactTraceField(key, value.take(240))
        }))
        event.outputSummary?.let { put("outputSummary", PrivacyGuard.redactForStorage(it, 500)) }
        event.provenance?.let { put("provenance", safe(it, 120)) }
        event.governance?.let { put("governancePresent", true) }
    }

    private fun safe(value: String, max: Int): String =
        PrivacyGuard.redactForStorage(value, max)

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
