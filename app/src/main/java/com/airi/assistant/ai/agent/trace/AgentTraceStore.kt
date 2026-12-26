package com.airi.assistant.ai.agent.trace

import com.airi.assistant.domain.logging.LoggingService
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.ExecutionTraceStatus
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.ArrayDeque

/**
 * File-backed persistence for already-redacted [AgentTrace]s.
 *
 * Isolated from Room on purpose: a failure here can never affect chat data,
 * and no schema migration is needed. Writes go to a temp file and are renamed
 * so a crash mid-write leaves the previous snapshot intact.
 */
class AgentTraceStore(private val file: File) {

    private val lock = Any()

    /** True after a read found the file unreadable (corrupt or over budget); see [save]. */
    @Volatile private var unreadable = false

    fun load(): List<AgentTrace> = synchronized(lock) {
        loadOrNull() ?: emptyList()
    }

    fun save(traces: List<AgentTrace>) = synchronized(lock) {
        // An unreadable file is moved aside instead of being silently overwritten by the next snapshot.
        if (unreadable) quarantineUnreadable()
        write(traces)
    }

    /**
     * Reads every record that can be read. One damaged record (for example one without an id) no longer
     * hides the whole history: it is skipped and counted. Only a file that is not a JSON array at all, or
     * one over the size budget, is reported as unreadable (null).
     */
    private fun loadOrNull(): List<AgentTrace>? {
        val result = runCatching<List<AgentTrace>?> {
            if (!file.exists()) return@runCatching emptyList()
            if (file.length() > MAX_STORE_BYTES) {
                LoggingService.warn("AIRI_TRACE", "Agent trace store exceeds its retention budget; ignoring oversized snapshot")
                return@runCatching null
            }
            val array = JSONArray(file.readText())
            var skipped = 0
            val readable = (0 until array.length()).mapNotNull { index ->
                runCatching { traceFromJson(array.getJSONObject(index)) }
                    .onFailure { skipped++ }
                    .getOrNull()
            }
            if (skipped > 0) {
                LoggingService.warn("AIRI_TRACE", "Agent trace store skipped $skipped damaged record(s); kept ${readable.size}")
            }
            // Records written by a NEWER app version are still read field-by-field (unknown fields are
            // ignored) but the downgrade is no longer silent: a later save rewrites them in this
            // version's shape.
            val newer = readable.count { it.schemaVersion > AgentTrace.CURRENT_SCHEMA_VERSION }
            if (newer > 0) {
                LoggingService.warn(
                    "AIRI_TRACE",
                    "Agent trace store holds $newer record(s) from a newer schema (> ${AgentTrace.CURRENT_SCHEMA_VERSION}); unknown fields are dropped on the next save",
                )
            }
            readable
        }.onFailure { LoggingService.error("AIRI_TRACE", "Agent trace store read failed; preserving existing file", it) }
            .getOrNull()
        unreadable = result == null
        return result
    }

    private fun quarantineFile(): File = File(file.parentFile, file.name + ".corrupt")

    private fun quarantineUnreadable() {
        runCatching {
            if (file.exists()) {
                Files.move(file.toPath(), quarantineFile().toPath(), StandardCopyOption.REPLACE_EXISTING)
                LoggingService.warn("AIRI_TRACE", "Unreadable agent trace store moved aside before the next save")
            }
        }.onFailure { LoggingService.error("AIRI_TRACE", "Agent trace store quarantine failed", it) }
        unreadable = false
    }

    private fun write(traces: List<AgentTrace>) {
        runCatching {
            // Diagnostics are disposable. Keep newest complete records and never
            // truncate JSON in the middle of a trace.
            val kept = ArrayDeque<JSONObject>()
            var bytes = 2L // []
            var dropped = 0
            traces.asReversed().forEach { trace ->
                var encoded = traceToJson(trace)
                var encodedBytes = encoded.toString().toByteArray(Charsets.UTF_8).size.toLong()
                if (bytes + encodedBytes + 1L > MAX_STORE_BYTES) {
                    // One oversized (typically the newest) record must not vanish: keep it without the
                    // bulky source timeline and say so, instead of losing the whole run.
                    encoded = traceToJson(trace.copy(timeline = emptyList(), timelineTruncated = true))
                    encodedBytes = encoded.toString().toByteArray(Charsets.UTF_8).size.toLong()
                }
                val separatorBytes = if (kept.isEmpty()) 0L else 1L
                if (bytes + encodedBytes + separatorBytes <= MAX_STORE_BYTES) {
                    kept.addFirst(encoded)
                    bytes += encodedBytes + separatorBytes
                } else {
                    dropped++
                }
            }
            if (dropped > 0) {
                LoggingService.warn("AIRI_TRACE", "Agent trace store retention budget dropped $dropped older record(s)")
            }
            val array = JSONArray()
            kept.forEach(array::put)
            file.parentFile?.mkdirs()
            // A unique temp file prevents concurrent writers from sharing and
            // corrupting one fixed .tmp path.
            val tmp = File(file.parentFile, ".${file.name}.${Thread.currentThread().id}.tmp")
            tmp.writeText(array.toString())
            try {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (atomicFailure: Exception) {
                // Some Android filesystems do not support ATOMIC_MOVE. A
                // fallback replacement must never delete the last known-good
                // snapshot before the replacement is known to be available.
                if (!tmp.renameTo(file)) throw atomicFailure
            }
        }.onFailure { error ->
            LoggingService.error("AIRI_TRACE", "Agent trace store write failed; previous snapshot was retained", error)
        }
    }

    fun deleteMatching(predicate: (AgentTrace) -> Boolean) = synchronized(lock) {
        // A corrupt file must never be interpreted as an empty valid store and
        // then overwritten by a delete operation.
        val existing = loadOrNull()
        if (existing == null) {
            // The file cannot be filtered record by record. Leaving it would keep the content the user
            // just asked to delete on disk until some later save, so remove it (it was unreadable anyway).
            removeUnreadable()
            return@synchronized
        }
        write(existing.filterNot(predicate))
    }

    private fun removeUnreadable() {
        runCatching {
            file.delete()
            quarantineFile().delete()
        }.onFailure { LoggingService.error("AIRI_TRACE", "Unreadable agent trace store could not be removed", it) }
        unreadable = false
        LoggingService.warn("AIRI_TRACE", "Unreadable agent trace store removed on delete request")
    }

    fun clear() = synchronized(lock) {
        runCatching { file.delete() }
            .onFailure { LoggingService.error("AIRI_TRACE", "Agent trace store clear failed", it) }
        runCatching { quarantineFile().delete() }
        unreadable = false
        // Interrupted writes leave ".<name>.<thread>.tmp" files that still hold trace content.
        runCatching {
            file.parentFile?.listFiles { f -> f.isFile && f.name.startsWith(".${file.name}.") && f.name.endsWith(".tmp") }
                ?.forEach { it.delete() }
        }.onFailure { LoggingService.error("AIRI_TRACE", "Agent trace store temp cleanup failed", it) }
    }

    internal companion object {
        const val MAX_STORE_BYTES: Long = 2L * 1024L * 1024L

        fun traceToJson(trace: AgentTrace): JSONObject = JSONObject().apply {
            put("schemaVersion", trace.schemaVersion)
            put("id", trace.id)
            put("traceId", trace.traceId)
            put("originalInput", trace.originalInput)
            put("finalResult", trace.finalResult)
            put("success", trace.success)
            put("answered", trace.answered)
            put("timestamp", trace.timestamp)
            put("executionId", trace.executionId)
            trace.messageId?.let { put("messageId", it) }
            put("sessionId", trace.sessionId)
            put("agentId", trace.agentId)
            put("agentVersion", trace.agentVersion)
            put("source", trace.source)
            trace.model?.let { put("model", it) }
            trace.provider?.let { put("provider", it) }
            trace.requestedModel?.let { put("requestedModel", it) }
            trace.requestedProvider?.let { put("requestedProvider", it) }
            trace.resolvedModel?.let { put("resolvedModel", it) }
            trace.resolvedProvider?.let { put("resolvedProvider", it) }
            trace.fallbackReason?.let { put("fallbackReason", it) }
            trace.estimatedOutputTokens?.let { put("estimatedOutputTokens", it) }
            trace.firstVisibleTokenLatencyMs?.let { put("firstVisibleTokenLatencyMs", it) }
            put("truncated", trace.truncated)
            put("droppedSteps", trace.droppedSteps)
            put("droppedAtIndex", trace.droppedAtIndex)
            put("timelineTruncated", trace.timelineTruncated)
            trace.terminalKind?.let { put("terminalKind", it) }
            // A running snapshot is persisted so a process death leaves evidence; it is read back as
            // an interrupted run, never as a run that is still going.
            if (trace.inProgress) put("interrupted", true)
            put("timeline", JSONArray().also { events -> trace.timeline.forEach { events.put(eventToJson(it)) } })
            put("steps", JSONArray().also { steps -> trace.steps.forEach { steps.put(stepToJson(it)) } })
        }

        fun traceFromJson(json: JSONObject): AgentTrace {
            val stepsJson = json.optJSONArray("steps") ?: JSONArray()
            val interrupted = json.optBoolean("interrupted", false)
            return AgentTrace(
                schemaVersion = json.optInt("schemaVersion", 1),
                id = json.getString("id"),
                traceId = json.optString("traceId", json.optString("id")),
                originalInput = json.optString("originalInput"),
                steps = (0 until stepsJson.length()).map { stepFromJson(stepsJson.getJSONObject(it)) },
                finalResult = json.optString("finalResult"),
                success = !interrupted && json.optBoolean("success", false),
                answered = !interrupted && json.optBoolean("answered", false),
                timestamp = json.optLong("timestamp", System.currentTimeMillis()),
                executionId = json.optString("executionId"),
                messageId = if (json.has("messageId")) json.getLong("messageId") else null,
                sessionId = json.optString("sessionId"),
                agentId = json.optString("agentId", AgentTrace.DEFAULT_AGENT_ID),
                agentVersion = json.optString("agentVersion", AgentTrace.DEFAULT_AGENT_VERSION),
                source = json.optString("source", AgentTrace.SOURCE_SKILL),
                model = if (json.has("model")) json.getString("model") else null,
                provider = if (json.has("provider")) json.getString("provider") else null,
                requestedModel = if (json.has("requestedModel")) json.getString("requestedModel") else null,
                requestedProvider = if (json.has("requestedProvider")) json.getString("requestedProvider") else null,
                resolvedModel = if (json.has("resolvedModel")) json.getString("resolvedModel") else null,
                resolvedProvider = if (json.has("resolvedProvider")) json.getString("resolvedProvider") else null,
                fallbackReason = if (json.has("fallbackReason")) json.getString("fallbackReason") else null,
                estimatedOutputTokens = if (json.has("estimatedOutputTokens")) json.getInt("estimatedOutputTokens") else null,
                firstVisibleTokenLatencyMs = if (json.has("firstVisibleTokenLatencyMs")) json.getLong("firstVisibleTokenLatencyMs") else null,
                truncated = json.optBoolean("truncated", false),
                droppedSteps = json.optInt("droppedSteps", 0),
                droppedAtIndex = json.optInt("droppedAtIndex", 0),
                timeline = (json.optJSONArray("timeline") ?: JSONArray()).let { events ->
                    (0 until events.length()).mapNotNull { index ->
                        runCatching { eventFromJson(events.getJSONObject(index)) }.getOrNull()
                    }
                },
                timelineTruncated = json.optBoolean("timelineTruncated", false),
                terminalKind = if (interrupted) INTERRUPTED_KIND
                else if (json.has("terminalKind")) json.getString("terminalKind") else null,
            )
        }

        /** Terminal kind given to a run that was still in progress when the process died. */
        const val INTERRUPTED_KIND = "INTERRUPTED"

        /**
         * Same codec as [com.airi.assistant.core.ExecutionTraceArchive], so the two stores can no longer
         * disagree: the exact tool name and the policy/approval governance evidence survive a restart.
         */
        private fun eventToJson(event: ExecutionTraceEvent): JSONObject =
            com.airi.assistant.core.ExecutionTraceArchive.eventToJson(event)

        private fun eventFromJson(json: JSONObject): ExecutionTraceEvent =
            runCatching { com.airi.assistant.core.ExecutionTraceArchive.eventFromJson(json) }
                .getOrElse { lenientEventFromJson(json) }

        /** Fallback for records the strict codec rejects (unknown kind, missing field); never throws. */
        private fun lenientEventFromJson(json: JSONObject): ExecutionTraceEvent = ExecutionTraceEvent(
            executionId = json.optString("executionId"),
            sequence = json.optLong("sequence"),
            timestampMs = json.optLong("timestampMs"),
            kind = runCatching { ExecutionTraceKind.valueOf(json.optString("kind")) }
                .getOrDefault(ExecutionTraceKind.REASONING_NOTE),
            status = runCatching { ExecutionTraceStatus.valueOf(json.optString("status")) }
                .getOrDefault(ExecutionTraceStatus.RUNNING),
            summary = json.optString("summary"),
            detail = json.optString("detail").takeIf { it.isNotBlank() },
            actionId = json.optString("actionId").takeIf { it.isNotBlank() },
            durationMs = if (json.has("durationMs")) json.optLong("durationMs") else null,
            errorCode = json.optString("errorCode").takeIf { it.isNotBlank() },
            sessionId = json.optString("sessionId"),
            taskId = json.optString("taskId").takeIf { it.isNotBlank() },
            runId = json.optString("runId").takeIf { it.isNotBlank() },
            stepId = json.optString("stepId").takeIf { it.isNotBlank() },
            messageId = if (json.has("messageId")) json.optLong("messageId") else null,
            machineTag = json.optString("machineTag").takeIf { it.isNotBlank() },
            parentId = json.optString("parentId").takeIf { it.isNotBlank() },
            inputParams = json.optJSONObject("inputParams")?.let { params ->
                params.keys().asSequence().associateWith { params.optString(it) }
            }.orEmpty(),
            outputSummary = json.optString("outputSummary").takeIf { it.isNotBlank() },
            provenance = json.optString("provenance").takeIf { it.isNotBlank() },
        )

        private fun stepToJson(step: AgentStep): JSONObject = JSONObject().apply {
            put("stepIndex", step.stepIndex)
            put("type", step.type.name)
            put("name", step.name)
            put("inputParams", JSONObject().also { params -> step.inputParams.forEach { (k, v) -> params.put(k, v) } })
            put("outputSummary", step.outputSummary)
            put("success", step.success)
            step.error?.let { put("error", it) }
            put("durationMs", step.durationMs)
            step.parentId?.let { put("parentId", it) }
            put("timestampMs", step.timestampMs)
            put("eventId", step.eventId)
            step.actionId?.let { put("actionId", it) }
            step.errorCode?.let { put("errorCode", it) }
            put("traceStatus", step.traceStatus.name)
            put("lifecycleKinds", JSONArray().also { kinds -> step.lifecycleKinds.forEach { kinds.put(it.name) } })
            put("orphanedParent", step.orphanedParent)
            put("sequence", step.sequence)
        }

        private fun stepFromJson(json: JSONObject): AgentStep {
            val paramsJson = json.optJSONObject("inputParams")
            val params = paramsJson?.keys()?.asSequence()?.associateWith { paramsJson.optString(it) }.orEmpty()
            return AgentStep(
                stepIndex = json.optInt("stepIndex"),
                type = runCatching { AgentStepType.valueOf(json.getString("type")) }.getOrDefault(AgentStepType.TASK_STEP),
                name = json.optString("name"),
                inputParams = params,
                outputSummary = json.optString("outputSummary"),
                success = json.optBoolean("success", true),
                error = if (json.has("error")) json.getString("error") else null,
                durationMs = json.optLong("durationMs", 0L),
                parentId = if (json.has("parentId")) json.getString("parentId") else null,
                timestampMs = json.optLong("timestampMs", 0L),
                eventId = json.optString("eventId"),
                actionId = if (json.has("actionId")) json.getString("actionId") else null,
                traceStatus = runCatching {
                    com.airi.assistant.core.ExecutionTraceStatus.valueOf(json.optString("traceStatus"))
                }.getOrDefault(com.airi.assistant.core.ExecutionTraceStatus.COMPLETED),
                lifecycleKinds = (json.optJSONArray("lifecycleKinds") ?: JSONArray()).let { kinds ->
                    (0 until kinds.length()).mapNotNull { index ->
                        runCatching { com.airi.assistant.core.ExecutionTraceKind.valueOf(kinds.getString(index)) }.getOrNull()
                    }
                },
                orphanedParent = json.optBoolean("orphanedParent", false),
                sequence = json.optLong("sequence", 0L),
                errorCode = if (json.has("errorCode")) json.getString("errorCode") else null,
            )
        }
    }
}
