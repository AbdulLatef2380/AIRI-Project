package com.airi.core.tasks

/**
 * Platform-neutral durable task contract (schema v1). Android Room remains an independent adapter;
 * adapters should map these fields explicitly rather than sharing a platform database implementation.
 */
const val TASK_SCHEMA_VERSION: Int = 1
const val TASK_CHECKPOINT_FORMAT_VERSION: Int = 1

/** Deliberately contains no credentials, binary attachments, or executable instructions. */
enum class TaskStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    SUCCEEDED,
    FAILED,
    CANCELLED
}

data class TaskCheckpoint(
    val formatVersion: Int = TASK_CHECKPOINT_FORMAT_VERSION,
    val updatedAtMillis: Long,
    /** Opaque, bounded textual progress state. Callers must redact secrets and omit large/blob data. */
    val content: String
) {
    init {
        require(formatVersion > 0)
        require(updatedAtMillis >= 0)
        require(content.length <= MAX_CHECKPOINT_CHARS) { "Checkpoint exceeds the supported size" }
    }

    companion object {
        const val MAX_CHECKPOINT_CHARS: Int = 262_144
    }
}

data class TaskSnapshot(
    val taskId: String,
    val kind: String,
    val status: TaskStatus,
    /** Optimistic concurrency token. Each accepted mutation increments this by exactly one. */
    val revision: Long,
    val schemaVersion: Int = TASK_SCHEMA_VERSION,
    /** Human-readable, non-secret summary; never a credential or an attachment body. */
    val summary: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val checkpoint: TaskCheckpoint? = null
) {
    init {
        require(taskId.isNotBlank())
        require(kind.isNotBlank())
        require(revision >= 0)
        require(schemaVersion > 0)
        require(createdAtMillis >= 0 && updatedAtMillis >= createdAtMillis)
        require(summary.length <= MAX_SUMMARY_CHARS)
    }

    companion object {
        const val MAX_SUMMARY_CHARS: Int = 8_192
    }
}

enum class TaskEventType {
    CREATED,
    STARTED,
    CHECKPOINT_SAVED,
    PAUSED,
    SUCCEEDED,
    FAILED,
    CANCEL_REQUESTED,
    RECOVERED_PAUSED
}

/** Typed, ordered, idempotently identified lifecycle event. No free-form detail/secrets are stored. */
data class TaskEvent(
    val eventId: String,
    val taskId: String,
    val sequence: Long,
    val type: TaskEventType,
    val occurredAtMillis: Long
) {
    init {
        require(eventId.isNotBlank() && taskId.isNotBlank())
        require(sequence > 0)
        require(occurredAtMillis >= 0)
    }
}

enum class TaskEventAppendResult {
    APPENDED,
    DUPLICATE,
    OUT_OF_ORDER,
    CONFLICT
}

/**
 * Synchronous persistence port shared by platform adapters. create and compareAndSet must be
 * transactional with their event; a failed CAS must leave both task and event history unchanged.
 */
interface TaskStore {
    fun create(snapshot: TaskSnapshot, initialEvent: TaskEvent): Boolean
    fun get(taskId: String): TaskSnapshot?
    fun list(status: TaskStatus? = null): List<TaskSnapshot>
    fun events(taskId: String): List<TaskEvent>
    fun appendEvent(event: TaskEvent): TaskEventAppendResult
    fun compareAndSet(snapshot: TaskSnapshot, expectedRevision: Long, event: TaskEvent? = null): Boolean
    fun close()
}

/**
 * Fail-safe restart policy: a process-local RUNNING task is paused, never resumed/replayed. Any
 * external side effect may already have happened, so a user or a higher-level policy must decide
 * whether to start a new attempt.
 */
object TaskRecoveryPolicy {
    fun onProcessRestart(snapshot: TaskSnapshot, nowMillis: Long): TaskSnapshot? {
        if (snapshot.status != TaskStatus.RUNNING) return null
        val now = nowMillis.coerceAtLeast(snapshot.updatedAtMillis)
        return snapshot.copy(
            status = TaskStatus.PAUSED,
            revision = snapshot.revision + 1,
            updatedAtMillis = now
        )
    }
}
