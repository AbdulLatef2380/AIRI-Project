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

    fun load(): List<AgentTrace> = synchronized(lock) {
        loadOrNull() ?: emptyList()
    }

    fun save(traces: List<AgentTrace>) = synchronized(lock) {
        write(traces)
    }

    private fun loadOrNull(): List<AgentTrace>? = runCatching {
        if (!file.exists()) return@runCatching emptyList()
        if (file.length() > MAX_STORE_BYTES) {
            LoggingService.warn("AIRI_TRACE", "Agent trace store exceeds its retention budget; ignoring oversized snapshot")
            return@runCatching null
        }
        val array = JSONArray(file.readText())
        (0 until array.length()).map { index ->
            traceFromJson(array.getJSONObject(index))
        }
    }.onFailure { LoggingService.error("AIRI_TRACE", "Agent trace store read failed; preserving existing file", it) }
        .getOrNull()

    private fun write(traces: List<AgentTrace>) {
        runCatching {
            // Diagnostics are disposable. Keep newest complete records and never
            // truncate JSON in the middle of a trace.
            val kept = ArrayDeque<JSONObject>()
            var bytes = 2L // []
            traces.asReversed().forEach { trace ->
                val encoded = traceToJson(trace)
                val encodedBytes = encoded.toString().toByteArray(Charsets.UTF_8).size.toLong()
                val separatorBytes = if (kept.isEmpty()) 0L else 1L
                if (bytes + encodedBytes + separatorBytes <= MAX_STORE_BYTES) {
                    kept.addFirst(encoded)
                    bytes += encodedBytes + separatorBytes
                }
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
        val existing = loadOrNull() ?: return@synchronized
        write(existing.filterNot(predicate))
    }

    fun clear() = synchronized(lock) {
        runCatching { file.delete() }
            .onFailure { LoggingService.error("AIRI_TRACE", "Agent trace store clear failed", it) }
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
            put("timeline", JSONArray().also { events -> trace.timeline.forEach { events.put(eventToJson(it)) } })
            put("steps", JSONArray().also { steps -> trace.steps.forEach { steps.put(stepToJson(it)) } })
        }

        fun traceFromJson(json: JSONObject): AgentTrace {
            val stepsJson = json.optJSONArray("steps") ?: JSONArray()
            return AgentTrace(
                schemaVersion = json.optInt("schemaVersion", 1),
                id = json.getString("id"),
                traceId = json.optString("traceId", json.optString("id")),
                originalInput = json.optString("originalInput"),
                steps = (0 until stepsJson.length()).map { stepFromJson(stepsJson.getJSONObject(it)) },
                finalResult = json.optString("finalResult"),
                success = json.optBoolean("success", false),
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
            )
        }

        private fun eventToJson(event: ExecutionTraceEvent): JSONObject = JSONObject().apply {
            put("executionId", event.executionId)
            put("sequence", event.sequence)
            put("timestampMs", event.timestampMs)
            put("kind", event.kind.name)
            put("status", event.status.name)
            put("summary", event.summary)
            event.detail?.let { put("detail", it) }
            event.actionId?.let { put("actionId", it) }
            event.durationMs?.let { put("durationMs", it) }
            event.errorCode?.let { put("errorCode", it) }
            put("sessionId", event.sessionId)
            event.taskId?.let { put("taskId", it) }
            event.runId?.let { put("runId", it) }
            event.stepId?.let { put("stepId", it) }
            event.messageId?.let { put("messageId", it) }
            event.machineTag?.let { put("machineTag", it) }
            event.parentId?.let { put("parentId", it) }
            put("inputParams", JSONObject().also { params -> event.inputParams.forEach { (k, v) -> params.put(k, v) } })
            event.outputSummary?.let { put("outputSummary", it) }
            event.provenance?.let { put("provenance", it) }
        }

        private fun eventFromJson(json: JSONObject): ExecutionTraceEvent = ExecutionTraceEvent(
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
            )
        }
    }
}
