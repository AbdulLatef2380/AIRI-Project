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
        val candidates = events.asSequence()
            .distinctBy { it.eventId }
            .sortedWith(compareBy<ExecutionTraceEvent> { it.timestampMs }.thenBy { it.sequence })
            .take(MAX_EVENTS)
            .toList()
        val safeMetadata = metadata.entries
            .filter { it.key in SAFE_METADATA_KEYS }
            .take(32)
            .associate { it.key.take(80) to safeMetadataValue(it.key, it.value) }
        var selected = candidates
        var body = body(selected, safeMetadata, exportedAtMs)
        val bodyLimit = (MAX_EXPORT_CHARS - 256).coerceAtLeast(1)
        while (body.length() > bodyLimit && selected.size > 1) {
            selected = selected.dropLast(1)
            body = body(selected, safeMetadata, exportedAtMs)
        }
        val truncated = selected.size < candidates.size || body.length() > bodyLimit
        val canonical = body.toString().take(bodyLimit)
        return JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAtMs", exportedAtMs)
            put("metadata", JSONObject(safeMetadata))
            put("events", body.getJSONArray("events"))
            put("eventCount", selected.size)
            put("truncated", truncated)
            put("sha256", sha256(canonical))
        }.toString()
    }

    private fun body(
        events: List<ExecutionTraceEvent>,
        metadata: Map<String, String>,
        exportedAtMs: Long,
    ): JSONObject = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("exportedAtMs", exportedAtMs)
        put("metadata", JSONObject(metadata))
        put("events", JSONArray().also { array -> events.forEach { array.put(toJson(it)) } })
        put("eventCount", events.size)
    }

    private fun toJson(event: ExecutionTraceEvent): JSONObject = JSONObject().apply {
        put("executionId", fingerprint(event.executionId))
        put("sequence", event.sequence)
        put("timestampMs", event.timestampMs)
        put("kind", event.kind.name)
        put("status", event.status.name)
        // Never export free-form summary/detail/output text. Pattern redaction is
        // not a proof that arbitrary user content is non-sensitive.
        put("evidenceType", event.kind.name.lowercase())
        put("evidenceSummary", evidenceSummary(event))
        event.actionId?.let { put("actionId", fingerprint(it)) }
        event.toolName?.let { put("toolName", safe(it, 120)) }
        event.durationMs?.let { put("durationMs", it.coerceIn(0L, 86_400_000L)) }
        event.errorCode?.let { put("errorCode", safe(it, 120)) }
        put("sessionId", fingerprint(event.sessionId))
        event.taskId?.let { put("taskId", fingerprint(it)) }
        event.runId?.let { put("runId", fingerprint(it)) }
        event.stepId?.let { put("stepId", fingerprint(it)) }
        event.messageId?.let { put("messageId", it) }
        event.machineTag?.let { put("machineTag", safe(it, 120)) }
        event.parentId?.let { put("parentId", fingerprint(it)) }
        // Parameter values are intentionally omitted. Even a redacted preview could
        // contain user content that is not classifiable by a pattern.
        put("inputParamKeys", JSONArray().also { keys ->
            event.inputParams.keys.take(32).forEach { key -> keys.put(fingerprint(key)) }
        })
        event.provenance?.let { put("provenance", safe(it, 120)) }
        event.governance?.let { put("governancePresent", true) }
    }

    private fun safe(value: String, max: Int): String =
        PrivacyGuard.redactForStorage(value, max)

    private fun fingerprint(value: String): String =
        sha256("trace-id:$value").take(32)

    private fun evidenceSummary(event: ExecutionTraceEvent): String = buildString {
        append(event.kind.name.lowercase())
        event.toolName?.let { append(":tool=").append(safe(it, 80)) }
        event.errorCode?.let { append(":error=").append(safe(it, 80)) }
    }

    private fun safeMetadataValue(key: String, value: String): String {
        val redacted = PrivacyGuard.redactTraceField(key, value.take(120))
        return if (redacted.matches(METADATA_VALUE_PATTERN)) redacted else "[REDACTED_METADATA]"
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private val SAFE_METADATA_KEYS = setOf(
        "appVersion", "rendererVersion", "traceSchemaVersion", "model",
        "provider", "buildType", "deviceTier",
    )
    private val METADATA_VALUE_PATTERN = Regex("[A-Za-z0-9_.:/-]{1,120}")
}
