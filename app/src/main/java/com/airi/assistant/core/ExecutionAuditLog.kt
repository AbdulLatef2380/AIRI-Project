package com.airi.assistant.core

import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Independent audit stream; it is not keyed by chat message/session. Individual records can never be
 * deleted or edited (the chain would break), but the whole stream is removed by [wipeForAccountDeletion]
 * so account deletion leaves no derived trace data on the device. Design decision: privacy wins over
 * keeping the chain after the owner deleted the account.
 */
object ExecutionAuditLog {
    const val MAX_BYTES = 8L * 1024L * 1024L
    const val RETENTION_AGE_MS = 90L * 24L * 60L * 60L * 1000L
    private val lock = Any()
    @Volatile private var file: File? = null
    @Volatile private var authenticator: AuditAuthenticator = Sha256AuditAuthenticator
    private val writer by lazy {
        ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue<Runnable>(1_024),
            { r -> Thread(r, "execution-audit-writer").apply { isDaemon = true } }, ThreadPoolExecutor.AbortPolicy())
    }
    @Volatile var lastFailureCode: String? = null
        private set

    enum class AppendResult { STORED, NOT_ATTACHED, CORRUPT_CHAIN, STORAGE_LIMIT, IO_FAILURE }
    data class Verification(val valid: Boolean, val records: Int, val failureCode: String? = null, val tailHash: String? = null, val tailSequence: Long = 0L)
    data class RetentionPolicy(val maxBytes: Long = MAX_BYTES, val maxAgeMs: Long = RETENTION_AGE_MS, val classification: String = "redacted_telemetry")
    @Volatile var retentionPolicy = RetentionPolicy()

    fun attach(target: File, auditAuthenticator: AuditAuthenticator = Sha256AuditAuthenticator) = synchronized(lock) {
        target.parentFile?.mkdirs()
        file = target
        authenticator = auditAuthenticator
        lastFailureCode = null
    }

    fun append(event: ExecutionTraceEvent): AppendResult = synchronized(lock) {
        val target = file ?: return AppendResult.NOT_ATTACHED
        appendPayload(target, "execution_trace", ExecutionTraceArchive.eventToJson(event))
    }

    fun appendGovernance(audit: ExecutionGovernanceAudit): AppendResult = synchronized(lock) {
        val target = file ?: return AppendResult.NOT_ATTACHED
        val a = audit.redacted()
        val payload = JSONObject().apply {
            put("type", a.type.name); put("decision", a.decision); put("policyVersion", a.policyVersion)
            put("actorId", a.actorId); put("reasonCode", a.reasonCode); put("actionId", a.actionId)
            a.executionId?.let { put("executionId", it) }; a.sessionId?.let { put("sessionId", it) }
            a.taskId?.let { put("taskId", it) }; a.runId?.let { put("runId", it) }; a.stepId?.let { put("stepId", it) }
            a.approvalId?.let { put("approvalId", it) }; a.scope?.let { put("scope", it) }
            a.expiresAtMs?.let { put("expiresAtMs", it) }; put("timestampMs", a.timestampMs)
        }
        appendPayload(target, "governance", payload)
    }

    /**
     * Removes the audit file, its head marker and any interrupted temp marker. Queued appends are
     * drained first so none can recreate the file afterwards. Returns false if a file could not be removed.
     */
    fun wipeForAccountDeletion(): Boolean {
        val target = synchronized(lock) { file } ?: return true
        runCatching { writer.submit(Runnable { }).get(5, TimeUnit.SECONDS) }
        return synchronized(lock) {
            val head = headFile(target)
            val candidates = listOf(target, head, File(head.parentFile, head.name + ".tmp"))
            val ok = candidates.map { f -> runCatching { f.delete() || !f.exists() }.getOrDefault(false) }.all { it }
            lastFailureCode = null
            ok
        }
    }

    /** Fail-open queue: trace producers do not block on fsync or a slow filesystem. */
    fun enqueue(event: ExecutionTraceEvent) {
        queue {
            when (append(event)) {
                AppendResult.STORED -> Unit
                AppendResult.NOT_ATTACHED -> lastFailureCode = "audit_not_attached"
                AppendResult.CORRUPT_CHAIN -> lastFailureCode = "corrupt_chain"
                AppendResult.STORAGE_LIMIT -> lastFailureCode = "retention_capacity_reached"
                AppendResult.IO_FAILURE -> lastFailureCode = "audit_write_failed"
            }
        }
    }

    fun enqueueGovernance(audit: ExecutionGovernanceAudit) {
        queue {
            when (appendGovernance(audit)) {
                AppendResult.STORED -> Unit
                AppendResult.NOT_ATTACHED -> lastFailureCode = "audit_not_attached"
                AppendResult.CORRUPT_CHAIN -> lastFailureCode = "corrupt_chain"
                AppendResult.STORAGE_LIMIT -> lastFailureCode = "retention_capacity_reached"
                AppendResult.IO_FAILURE -> lastFailureCode = "audit_write_failed"
            }
        }
    }

    private fun queue(block: () -> Unit) {
        try { writer.execute { block() } } catch (_: java.util.concurrent.RejectedExecutionException) { lastFailureCode = "audit_queue_full" }
    }

    private fun appendPayload(target: File, type: String, payload: JSONObject): AppendResult = try {
        target.parentFile?.mkdirs()
        FileChannel.open(target.toPath(), StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                val before = verifyFile(target)
                if (!before.valid) return fail(AppendResult.CORRUPT_CHAIN, "corrupt_chain")
                val timestamp = payload.optLong("timestampMs", System.currentTimeMillis())
                val retentionNow = System.currentTimeMillis()
                if (!pruneByRetention(target, channel, retentionNow, payload.toString().length + 512)) {
                    return fail(AppendResult.IO_FAILURE, "audit_head_update_failed")
                }
                if (timestamp < retentionNow - retentionPolicy.maxAgeMs.coerceAtLeast(1L)) {
                    return fail(AppendResult.STORAGE_LIMIT, "event_outside_retention_window")
                }
                val current = verifyFile(target)
                if (!current.valid) return fail(AppendResult.CORRUPT_CHAIN, "retention_rechain_failed")
                val frame = frame(current.tailSequence + 1L, timestamp, type, retentionPolicy.classification, current.tailHash.orEmpty(), payload)
                val bytes = (frame.toString() + "\n").toByteArray(StandardCharsets.UTF_8)
                if (channel.size() + bytes.size > retentionPolicy.maxBytes.coerceAtLeast(1024L)) {
                    return fail(AppendResult.STORAGE_LIMIT, "retention_capacity_reached")
                }
                channel.position(channel.size())
                channel.write(ByteBuffer.wrap(bytes))
                channel.force(true)
                if (!writeHead(target, frame.getLong("sequence"), frame.getString("hash"))) {
                    return fail(AppendResult.IO_FAILURE, "audit_head_update_failed")
                }
                lastFailureCode = null
                AppendResult.STORED
            }
        }
    } catch (_: Exception) {
        fail(AppendResult.IO_FAILURE, "audit_write_failed")
    }

    /** Only retention may compact old rows; its checkpoint records the pruned sequence/hash and policy. */
    private fun pruneByRetention(target: File, channel: FileChannel, nowMs: Long, incomingBytes: Int): Boolean {
        if (!target.exists() || target.length() == 0L) return true
        val rows = target.readLines(StandardCharsets.UTF_8).map(::JSONObject)
        if (rows.isEmpty()) return true
        val cutoff = nowMs - retentionPolicy.maxAgeMs.coerceAtLeast(1L)
        var removeCount = rows.indexOfFirst { it.getLong("timestampMs") >= cutoff }.let { if (it < 0) rows.size else it }
        val maxBytes = retentionPolicy.maxBytes.coerceAtLeast(1024L)
        fun keptBytes(from: Int) = rows.drop(from).sumOf { it.toString().toByteArray(StandardCharsets.UTF_8).size + 1 }.toLong()
        while (removeCount < rows.size && keptBytes(removeCount) + incomingBytes > maxBytes - 512L) removeCount++
        if (removeCount == 0) return true
        val lastRemoved = rows[removeCount - 1]
        val through = lastRemoved.getLong("sequence")
        val checkpointPayload = JSONObject().apply {
            put("prunedCount", removeCount); put("prunedThroughSequence", through)
            put("prunedThroughHash", lastRemoved.getString("hash"))
            put("retentionMaxAgeMs", retentionPolicy.maxAgeMs); put("retentionMaxBytes", retentionPolicy.maxBytes)
            put("timestampMs", nowMs)
        }
        val checkpoint = frame(through, nowMs, "retention_checkpoint", "retention_metadata", "", checkpointPayload)
        val output = mutableListOf(checkpoint.toString())
        var previous = checkpoint.getString("hash")
        rows.drop(removeCount).forEach { old ->
            val refreshed = frame(
                old.getLong("sequence"), old.getLong("timestampMs"), old.getString("recordType"),
                old.getString("classification"), previous, old.getJSONObject("payload"),
            )
            output += refreshed.toString()
            previous = refreshed.getString("hash")
        }
        val bytes = (output.joinToString("\n") + "\n").toByteArray(StandardCharsets.UTF_8)
        channel.truncate(0L); channel.position(0L); channel.write(ByteBuffer.wrap(bytes)); channel.force(true)
        return writeHead(target, JSONObject(output.last()).getLong("sequence"), previous)
    }

    fun verify(): Verification = synchronized(lock) {
        val target = file ?: return Verification(false, 0, "not_attached")
        val result = verifyFile(target)
        if (!result.valid) lastFailureCode = result.failureCode ?: "corrupt_chain"
        result
    }

    private fun verifyFile(target: File): Verification {
        if (!target.exists() || target.length() == 0L) {
            return if (headFile(target).exists()) Verification(false, 0, "audit_head_mismatch", "", 0L)
            else Verification(true, 0, null, "", 0L)
        }
        var previous = ""
        var expectedSequence = 1L
        var tailSequence = 0L
        var count = 0
        return try {
            target.useLines(StandardCharsets.UTF_8) { lines ->
                for (line in lines) {
                    if (line.isBlank()) return Verification(false, count, "blank_record", previous, tailSequence)
                    val json = JSONObject(line)
                    val sequence = json.getLong("sequence")
                    val type = json.getString("recordType")
                    val prior = json.optString("previousHash")
                    if (count == 0 && type == "retention_checkpoint" && prior.isBlank()) expectedSequence = sequence
                    if (sequence != expectedSequence) return Verification(false, count, "sequence_mismatch", previous, tailSequence)
                    if (prior != previous) return Verification(false, count, "previous_hash_mismatch", previous, tailSequence)
                    val stored = json.getString("hash")
                    val keyVersion = json.getString("keyVersion")
                    if (keyVersion != authenticator.version) return Verification(false, count, "unknown_key_version", previous, tailSequence)
                    val expected = authenticator.authenticate(canonical(sequence, json.getLong("timestampMs"), type, json.getString("classification"), keyVersion, prior, json.getJSONObject("payload").toString()))
                    if (!MessageDigest.isEqual(stored.toByteArray(StandardCharsets.US_ASCII), expected.toByteArray(StandardCharsets.US_ASCII))) {
                        return Verification(false, count, "hash_mismatch", previous, tailSequence)
                    }
                    previous = stored; tailSequence = sequence; expectedSequence = sequence + 1L; count++
                }
            }
            val head = headFile(target)
            if (!head.isFile) return Verification(false, count, "audit_head_missing", previous, tailSequence)
            val marker = JSONObject(head.readText(StandardCharsets.UTF_8))
            val keyVersion = marker.getString("keyVersion")
            val markerSequence = marker.getLong("tailSequence")
            val markerHash = marker.getString("tailHash")
            val markerTag = marker.getString("tag")
            if (keyVersion != authenticator.version) return Verification(false, count, "audit_head_key_version", previous, tailSequence)
            val expectedTag = authenticator.authenticate(headCanonical(markerSequence, markerHash, keyVersion))
            if (markerSequence != tailSequence || markerHash != previous ||
                !MessageDigest.isEqual(markerTag.toByteArray(StandardCharsets.US_ASCII), expectedTag.toByteArray(StandardCharsets.US_ASCII))) {
                return Verification(false, count, "audit_head_mismatch", previous, tailSequence)
            }
            Verification(true, count, null, previous, tailSequence)
        } catch (_: Exception) {
            Verification(false, count, "corrupt_record", previous, tailSequence)
        }
    }

    private fun frame(seq: Long, ts: Long, type: String, classification: String, previous: String, payload: JSONObject) = JSONObject().apply {
        val algorithm = if (authenticator.version.startsWith("android-keystore")) "HMAC-SHA-256" else "SHA-256"
        put("sequence", seq); put("timestampMs", ts); put("recordType", type); put("classification", classification)
        put("algorithm", algorithm); put("keyVersion", authenticator.version); put("previousHash", previous)
        put("payload", payload); put("hash", authenticator.authenticate(canonical(seq, ts, type, classification, authenticator.version, previous, payload.toString())))
    }

    private fun canonical(seq: Long, ts: Long, type: String, classification: String, keyVersion: String, previous: String, payload: String) =
        "v1|$seq|$ts|$type|$classification|$keyVersion|$previous|$payload"

    private fun headCanonical(sequence: Long, hash: String, keyVersion: String) = "audit-head-v1|$sequence|$hash|$keyVersion"

    private fun headFile(target: File) = File(target.parentFile, "${target.name}.head")

    private fun writeHead(target: File, sequence: Long, hash: String): Boolean = runCatching {
        val keyVersion = authenticator.version
        val marker = JSONObject().apply {
            put("tailSequence", sequence)
            put("tailHash", hash)
            put("keyVersion", keyVersion)
            put("tag", authenticator.authenticate(headCanonical(sequence, hash, keyVersion)))
        }
        val destination = headFile(target)
        val temporary = File(destination.parentFile, "${destination.name}.tmp")
        FileChannel.open(temporary.toPath(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE).use { channel ->
            channel.write(ByteBuffer.wrap(marker.toString().toByteArray(StandardCharsets.UTF_8)))
            channel.force(true)
        }
        try {
            java.nio.file.Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(temporary.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        true
    }.getOrDefault(false)

    private fun fail(result: AppendResult, code: String): AppendResult { lastFailureCode = code; return result }

    internal fun resetForTests() = synchronized(lock) { file = null; authenticator = Sha256AuditAuthenticator; lastFailureCode = null; retentionPolicy = RetentionPolicy() }
}
