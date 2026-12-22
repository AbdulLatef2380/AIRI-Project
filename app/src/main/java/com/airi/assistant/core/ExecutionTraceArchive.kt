package com.airi.assistant.core

import com.airi.assistant.domain.logging.LoggingService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors

/**
 * Durable copy of each assistant message's execution trace, keyed by the Room
 * message id. Without it the inline trace on a message disappears once the
 * process dies, because [ChatMessage.executionTraceSnapshot] is UI-only.
 *
 * File-backed rather than a Room column so no schema migration touches chat
 * data. Events were already redacted by [ExecutionStatusBus] before they get here.
 * Reads are lazy and must run off the main thread.
 */
object ExecutionTraceArchive {

    @Volatile var maxMessages = 200

    /**
     * Cap for one conversation. When it is reached the oldest trace of that same
     * conversation is dropped first, so a long chat never pushes out the traces
     * of other chats. The global [maxMessages] stays as the overall ceiling.
     */
    @Volatile var maxMessagesPerSession = 100

    private val lock = Any()
    /** Serializes file replacement/deletion with writers that have already passed their generation check. */
    private val ioLock = Any()
    private var file: File? = null
    private var loaded = false
    private var writeGeneration = 0L
    /** Invalidates producers that began before an account wipe or storage reattachment. */
    private var archiveEpoch = 0L
    private val entries = LinkedHashMap<Long, List<ExecutionTraceEvent>>()
    private val writer by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "execution-trace-archive").apply { isDaemon = true } }
    }

    fun attach(target: File) = synchronized(ioLock) {
        synchronized(lock) {
            file = target
            loaded = false
            archiveEpoch += 1
            writeGeneration += 1
            entries.clear()
        }
    }

    /** Capture at execution start so deletion can reject a trace produced by an older request. */
    fun captureWriteEpoch(): Long = synchronized(lock) { archiveEpoch }

    /** Stores the trace only if its producer still belongs to the current archive epoch. */
    fun put(messageId: Long, events: List<ExecutionTraceEvent>, expectedArchiveEpoch: Long) {
        if (events.isEmpty()) return
        val canonicalEvents = canonicalize(events)
        if (canonicalEvents.isEmpty()) return
        val snapshot = synchronized(lock) {
            if (expectedArchiveEpoch != archiveEpoch) return
            val target = file ?: return
            if (!ensureLoaded(target)) return
            entries.remove(messageId)
            entries[messageId] = canonicalEvents
            evictOldestInSession(sessionOf(canonicalEvents))
            while (entries.size > maxMessages) entries.remove(entries.keys.first())
            writeGeneration += 1
            writeGeneration to entries.toMap()
        }
        writer.execute { write(snapshot.second, snapshot.first) }
    }

    /** Returns stored traces for the given message ids. Call off the main thread. */
    fun getAll(messageIds: Collection<Long>): Map<Long, List<ExecutionTraceEvent>> = synchronized(lock) {
        val target = file ?: return emptyMap()
        if (!ensureLoaded(target)) return emptyMap()
        messageIds.mapNotNull { id -> entries[id]?.let { id to it } }.toMap()
    }

    /** Exports only the requested archived evidence; payloads are redacted by the exporter. */
    fun export(messageIds: Collection<Long>, metadata: Map<String, String> = emptyMap()): String {
        val events = getAll(messageIds).values.flatten()
        return ExecutionTraceExport.toJson(events, metadata)
    }

    /** Deletes the durable trace belonging to one chat message. */
    fun deleteMessage(messageId: Long) {
        if (messageId <= 0L) return
        removeEntries { it == messageId }
    }

    /** Deletes every durable trace whose events belong to the given chat session. */
    fun deleteSession(sessionId: String) {
        val normalized = sessionId.trim()
        if (normalized.isBlank()) return
        removeEntries { id -> entries[id].orEmpty().any { it.sessionId == normalized } }
    }

    /** Removes all archived traces as part of account deletion. */
    fun clear() = synchronized(ioLock) {
        val target = synchronized(lock) {
            entries.clear()
            loaded = true
            archiveEpoch += 1
            writeGeneration += 1
            file
        }
        target?.let { target ->
            // The previous-generation backup and any interrupted temp file hold
            // copies of traces the user deleted, so they must go with the main file.
            listOf(target, backupFile(target), tempFile(target)).forEach { candidate ->
                runCatching { candidate.delete() }
                    .onFailure { LoggingService.error("AIRI_TRACE", "Execution trace archive clear failed: ${candidate.name}", it) }
            }
        }
    }

    private fun sessionOf(events: List<ExecutionTraceEvent>): String =
        events.firstOrNull { it.sessionId.isNotBlank() }?.sessionId.orEmpty()

    /** Caller holds [lock]. Drops the oldest traces of [sessionId] beyond the per-session cap. */
    private fun evictOldestInSession(sessionId: String) {
        if (sessionId.isBlank()) return
        val limit = maxMessagesPerSession.coerceAtLeast(1)
        val owned = entries.entries.filter { sessionOf(it.value) == sessionId }.map { it.key }
        if (owned.size <= limit) return
        owned.take(owned.size - limit).forEach { entries.remove(it) }
    }

    private fun removeEntries(predicate: (Long) -> Boolean) {
        val snapshot = synchronized(lock) {
            val target = file ?: return
            if (!ensureLoaded(target)) return
            val removed = entries.keys.filter(predicate)
            if (removed.isEmpty()) return
            removed.forEach(entries::remove)
            writeGeneration += 1
            writeGeneration to entries.toMap()
        }
        // A deletion must not leave the removed traces behind in the .bak copy.
        writer.execute { write(snapshot.second, snapshot.first, purgeBackup = true) }
    }

    private fun ensureLoaded(target: File): Boolean {
        if (loaded) return true
        val candidates = listOf(target, backupFile(target), tempFile(target))
        for ((index, candidate) in candidates.withIndex()) {
            val parsed = readEntries(candidate) ?: continue
            entries.clear()
            parsed.toList().takeLast(maxMessages.coerceAtLeast(1)).forEach { (messageId, events) ->
                entries[messageId] = events
            }
            loaded = true
            if (index != 0) {
                LoggingService.warn("AIRI_TRACE", "Recovered execution trace archive from ${candidate.name}")
                restoreRecoveredFile(candidate, target)
            }
            return true
        }
        // A corrupt archive must not poison every subsequent read forever. Keep
        // the in-memory view empty and wait for the next successful write.
        entries.clear()
        loaded = true
        if (target.exists() && target.length() > 0L) {
            LoggingService.error("AIRI_TRACE", "Execution trace archive was invalid; ignored without publishing partial entries")
        }
        return true
    }

    private fun write(snapshot: Map<Long, List<ExecutionTraceEvent>>, generation: Long, purgeBackup: Boolean = false) {
        synchronized(ioLock) {
            val target = synchronized(lock) {
                if (generation != writeGeneration) return
                file
            } ?: return
            runCatching {
                val bounded = LinkedHashMap(snapshot)
                var array = encodeEntries(bounded)
                var droppedForBudget = 0
                while (array.toString().toByteArray(StandardCharsets.UTF_8).size > MAX_ARCHIVE_BYTES && bounded.isNotEmpty()) {
                    bounded.remove(bounded.keys.first())
                    droppedForBudget++
                    array = encodeEntries(bounded)
                }
                if (droppedForBudget > 0) {
                    // Never silent: the oldest message traces leave the archive when the size budget is reached.
                    LoggingService.warn("AIRI_TRACE", "Execution trace archive budget dropped $droppedForBudget oldest message trace(s)")
                }
                target.parentFile?.mkdirs()
                val tmp = tempFile(target)
                val backup = backupFile(target)
                tmp.writeText(array.toString(), StandardCharsets.UTF_8)
                check(readEntries(tmp) != null) { "archive snapshot validation failed" }
                if (purgeBackup) {
                    // Data was deliberately deleted: never keep the previous generation.
                    backup.delete()
                } else if (target.exists() && target.length() > 0L) {
                    Files.copy(target.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                try {
                    Files.move(
                        tmp.toPath(),
                        target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (atomicFailure: Exception) {
                    runCatching {
                        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }.onFailure {
                        throw it
                    }
                }
                tmp.delete()
            }.onFailure { error ->
                LoggingService.error("AIRI_TRACE", "Execution trace archive write failed", error)
                tempFile(target).delete()
            }
        }
    }

    private fun readEntries(candidate: File): LinkedHashMap<Long, List<ExecutionTraceEvent>>? {
        if (!candidate.exists() || candidate.length() == 0L) return LinkedHashMap()
        if (candidate.length() > MAX_ARCHIVE_BYTES) return null
        return runCatching {
            val array = JSONArray(candidate.readText(StandardCharsets.UTF_8))
            LinkedHashMap<Long, List<ExecutionTraceEvent>>().also { loadedEntries ->
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val events = item.getJSONArray("events")
                    loadedEntries[item.getLong("messageId")] = canonicalize((0 until events.length()).map {
                        eventFromJson(events.getJSONObject(it))
                    })
                }
            }
        }.getOrNull()
    }

    private fun restoreRecoveredFile(source: File, target: File) {
        runCatching {
            target.parentFile?.mkdirs()
            Files.copy(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            if (source.name.endsWith(".tmp")) source.delete()
        }.onFailure { LoggingService.error("AIRI_TRACE", "Recovered archive could not be restored", it) }
    }

    private fun encodeEntries(entries: Map<Long, List<ExecutionTraceEvent>>): JSONArray = JSONArray().also { array ->
        entries.forEach { (messageId, events) ->
            array.put(JSONObject().apply {
                put("messageId", messageId)
                put("events", JSONArray().also { list -> events.forEach { list.put(eventToJson(it)) } })
            })
        }
    }

    private fun tempFile(target: File): File = File(target.parentFile, target.name + ".tmp")
    private fun backupFile(target: File): File = File(target.parentFile, target.name + ".bak")

    private const val MAX_ARCHIVE_BYTES = 4L * 1024L * 1024L

    internal fun eventToJson(event: ExecutionTraceEvent): JSONObject = JSONObject().apply {
        // Additive marker (see PersistedContractVersions): records without it are version 1.
        put("schemaVersion", PersistedContractVersions.ARCHIVE_EVENT_SCHEMA_VERSION)
        put("executionId", event.executionId)
        put("sequence", event.sequence)
        put("timestampMs", event.timestampMs)
        put("kind", event.kind.name)
        put("status", event.status.name)
        put("summary", event.summary)
        event.detail?.let { put("detail", it) }
        event.actionId?.let { put("actionId", it) }
        event.toolName?.let { put("toolName", it) }
        event.durationMs?.let { put("durationMs", it) }
        event.errorCode?.let { put("errorCode", it) }
        put("sessionId", event.sessionId)
        event.taskId?.let { put("taskId", it) }
        event.runId?.let { put("runId", it) }
        event.stepId?.let { put("stepId", it) }
        event.messageId?.let { put("messageId", it) }
        event.machineTag?.let { put("machineTag", it) }
        event.parentId?.let { put("parentId", it) }
        put("inputParams", JSONObject().also { params -> event.inputParams.forEach { (key, value) -> params.put(key, value) } })
        event.outputSummary?.let { put("outputSummary", it) }
        event.provenance?.let { put("provenance", it) }
        event.governance?.let { audit -> put("governance", JSONObject().apply {
            put("type", audit.type.name); put("decision", audit.decision)
            put("policyVersion", audit.policyVersion); put("actorId", audit.actorId)
            put("reasonCode", audit.reasonCode); put("actionId", audit.actionId)
            audit.executionId?.let { put("executionId", it) }; audit.sessionId?.let { put("sessionId", it) }
            audit.taskId?.let { put("taskId", it) }; audit.runId?.let { put("runId", it) }
            audit.stepId?.let { put("stepId", it) }; audit.approvalId?.let { put("approvalId", it) }
            audit.scope?.let { put("scope", it) }; audit.expiresAtMs?.let { put("expiresAtMs", it) }
            put("timestampMs", audit.timestampMs)
        }) }
    }

    /** Version of one stored event record; a record written before the field existed is version 1. */
    internal fun schemaVersionOf(json: JSONObject): Int =
        json.optInt("schemaVersion", PersistedContractVersions.ARCHIVE_EVENT_LEGACY_SCHEMA_VERSION)

    /**
     * Reads every version. Newer additive fields are ignored; a newer record is still read rather than
     * dropped, so downgrading never discards trace history.
     */
    internal fun eventFromJson(json: JSONObject): ExecutionTraceEvent = ExecutionTraceEvent(
        executionId = json.getString("executionId"),
        sequence = json.getLong("sequence"),
        timestampMs = json.getLong("timestampMs"),
        kind = ExecutionTraceKind.valueOf(json.getString("kind")),
        status = json.optString("status").takeIf { it.isNotBlank() }
            ?.let { runCatching { ExecutionTraceStatus.valueOf(it) }.getOrNull() }
            ?: ExecutionTraceKind.valueOf(json.getString("kind")).let { it.defaultStatusForArchive() },
        summary = json.optString("summary"),
        detail = if (json.has("detail")) json.getString("detail") else null,
        actionId = if (json.has("actionId")) json.getString("actionId") else null,
        toolName = if (json.has("toolName")) json.getString("toolName") else null,
        durationMs = if (json.has("durationMs")) json.getLong("durationMs") else null,
        errorCode = if (json.has("errorCode")) json.getString("errorCode") else null,
        sessionId = json.optString("sessionId"),
        taskId = if (json.has("taskId")) json.getString("taskId") else null,
        runId = if (json.has("runId")) json.getString("runId") else null,
        stepId = if (json.has("stepId")) json.getString("stepId") else null,
        messageId = if (json.has("messageId")) json.getLong("messageId") else null,
        machineTag = if (json.has("machineTag")) json.getString("machineTag") else null,
        parentId = if (json.has("parentId")) json.getString("parentId") else null,
        inputParams = json.optJSONObject("inputParams")?.let { params ->
            params.keys().asSequence().associateWith { key -> params.optString(key) }
        }.orEmpty(),
        outputSummary = if (json.has("outputSummary")) json.getString("outputSummary") else null,
        provenance = if (json.has("provenance")) json.getString("provenance") else null,
        governance = json.optJSONObject("governance")?.let { audit -> ExecutionGovernanceAudit(
            type = runCatching { GovernanceAuditType.valueOf(audit.getString("type")) }.getOrDefault(GovernanceAuditType.POLICY_DECISION),
            decision = audit.optString("decision"), policyVersion = audit.optString("policyVersion"),
            actorId = audit.optString("actorId"), reasonCode = audit.optString("reasonCode"),
            actionId = audit.optString("actionId"), executionId = audit.optString("executionId").takeIf { it.isNotBlank() },
            sessionId = audit.optString("sessionId").takeIf { it.isNotBlank() }, taskId = audit.optString("taskId").takeIf { it.isNotBlank() },
            runId = audit.optString("runId").takeIf { it.isNotBlank() }, stepId = audit.optString("stepId").takeIf { it.isNotBlank() },
            approvalId = audit.optString("approvalId").takeIf { it.isNotBlank() }, scope = audit.optString("scope").takeIf { it.isNotBlank() },
            expiresAtMs = if (audit.has("expiresAtMs")) audit.optLong("expiresAtMs") else null,
            timestampMs = audit.optLong("timestampMs", json.optLong("timestampMs")),
        ).redacted() },
    )

    /** Canonical source ordering used after a restart and after repeated saves. */
    internal fun canonicalize(events: List<ExecutionTraceEvent>): List<ExecutionTraceEvent> =
        events.asSequence()
            .filter { it.executionId.isNotBlank() && it.summary.isNotBlank() }
            .distinctBy(ExecutionTraceEvent::eventId)
            .sortedWith(compareBy<ExecutionTraceEvent> { it.sequence }.thenBy { it.timestampMs }.thenBy { it.eventId })
            .toList()
}

private fun ExecutionTraceKind.defaultStatusForArchive(): ExecutionTraceStatus = when (this) {
    ExecutionTraceKind.TOOL_REQUESTED,
    ExecutionTraceKind.POLICY_DECISION,
    ExecutionTraceKind.APPROVAL_REQUESTED -> ExecutionTraceStatus.PENDING
    ExecutionTraceKind.TOOL_DISPATCHED,
    ExecutionTraceKind.NEXT_MODEL_REQUEST -> ExecutionTraceStatus.RUNNING
    ExecutionTraceKind.WAITING_FOR_APPROVAL,
    ExecutionTraceKind.APPROVAL_WAITING -> ExecutionTraceStatus.WAITING
    ExecutionTraceKind.TOOL_FAILED, ExecutionTraceKind.FAILED, ExecutionTraceKind.TIMED_OUT,
    ExecutionTraceKind.VERIFICATION_FAILED, ExecutionTraceKind.APPROVAL_TIMEOUT,
    ExecutionTraceKind.APPROVAL_REJECTED, ExecutionTraceKind.APPROVAL_EXPIRED,
    ExecutionTraceKind.APPROVAL_DECISION_UNAVAILABLE -> ExecutionTraceStatus.FAILED
    ExecutionTraceKind.TOOL_CANCELLED, ExecutionTraceKind.CANCELLED, ExecutionTraceKind.APPROVAL_CANCELLED -> ExecutionTraceStatus.CANCELLED
    ExecutionTraceKind.TOOL_COMPLETED, ExecutionTraceKind.STEP_COMPLETED,
    ExecutionTraceKind.TOOL_OUTPUT, ExecutionTraceKind.RESULT_RETURNED,
    ExecutionTraceKind.VERIFICATION_PASSED,
    ExecutionTraceKind.COMPLETED, ExecutionTraceKind.APPROVAL_APPROVED,
    ExecutionTraceKind.APPROVAL_EXECUTED -> ExecutionTraceStatus.COMPLETED
    ExecutionTraceKind.RECOVERING -> ExecutionTraceStatus.RECOVERING
    else -> ExecutionTraceStatus.RUNNING
}
