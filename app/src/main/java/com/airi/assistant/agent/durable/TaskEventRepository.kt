package com.airi.assistant.agent.durable

import com.airi.assistant.core.CanonicalTaskEvent
import com.airi.assistant.memory.AiriDatabase
import java.security.MessageDigest

/** Stable keyset position. Sequence is unique per task; eventId is the deterministic tie-breaker. */
data class TaskEventCursor(val sequence: Long, val eventId: String)

data class TaskEventPage(
    val events: List<CanonicalTaskEvent>,
    val nextCursor: TaskEventCursor?,
)

/** Public persistence boundary for the canonical journal and its transactional projection outbox. */
class TaskEventRepository(
    private val database: AiriDatabase,
    private val codec: DurableTaskJsonCodec = DurableTaskJsonCodec(),
    /** Fault injection for transaction rollback tests; production callers leave this unset. */
    private val beforeCommit: (() -> Unit)? = null,
) {
    private val dao get() = database.durableTaskDao()

    sealed interface AppendResult {
        data class Inserted(val event: CanonicalTaskEvent) : AppendResult
        data class Duplicate(val event: CanonicalTaskEvent) : AppendResult
        data class Conflict(val eventId: String) : AppendResult
        data class InvalidParent(val eventId: String, val parentId: String) : AppendResult
    }

    /** Event, task aggregate transition, and projection command commit or roll back together. */
    fun append(event: CanonicalTaskEvent, taskStatus: String? = null): AppendResult {
        require(event.taskId != null) { "Canonical durable events require taskId" }
        var result: AppendResult? = null
        database.runInTransaction {
            val existing = dao.eventById(event.eventId)
            if (existing != null) {
                val existingEvent = existing.toCanonicalEvent()
                if (!sameLogicalEvent(existingEvent, event)) {
                    result = AppendResult.Conflict(event.eventId)
                    return@runInTransaction
                }
                enqueueProjection(event.eventId, checkNotNull(event.taskId), event.recordedAt)
                result = AppendResult.Duplicate(existingEvent)
                return@runInTransaction
            }

            val taskId = checkNotNull(event.taskId)
            event.parentId?.let { parentId ->
                val parent = dao.eventById(parentId)
                if (parent == null || parent.source != DurableTaskEventEntity.SOURCE_CANONICAL || parent.taskId != taskId ||
                    parent.taskRunId != event.taskRunId
                ) {
                    result = AppendResult.InvalidParent(event.eventId, parentId)
                    return@runInTransaction
                }
            }
            val stored = event.copy(sequence = dao.maxEventSequence(taskId) + 1L)
            val row = stored.toEntity()
            if (dao.insertCanonicalEvent(row) == -1L) {
                val raced = dao.eventById(event.eventId)?.toCanonicalEvent()
                result = if (raced != null && sameLogicalEvent(raced, event)) {
                    enqueueProjection(event.eventId, taskId, event.recordedAt)
                    AppendResult.Duplicate(raced)
                } else AppendResult.Conflict(event.eventId)
                return@runInTransaction
            }

            if (taskStatus != null) applyTaskStatusTransition(stored, taskStatus)
            enqueueProjection(stored.eventId, taskId, stored.recordedAt)
            beforeCommit?.invoke()
            result = AppendResult.Inserted(stored)
        }
        return checkNotNull(result)
    }

    fun taskExists(taskId: String): Boolean = dao.task(taskId) != null

    fun event(eventId: String): CanonicalTaskEvent? = dao.eventById(eventId)?.toCanonicalEvent()

    fun canonicalEvent(eventId: String): CanonicalTaskEvent? = dao.eventById(eventId)
        ?.takeIf { it.source == DurableTaskEventEntity.SOURCE_CANONICAL }
        ?.toCanonicalEvent()

    fun canonicalTaskIds(): List<String> = dao.canonicalTaskIds()

    fun projectionOutbox(eventId: String): DurableTaskOutboxEntity? = dao.outboxEvent(eventId)

    /** Backfills a projection command for canonical rows written before the outbox was introduced. */
    fun ensureProjectionOutbox(event: CanonicalTaskEvent) {
        val taskId = requireNotNull(event.taskId) { "Canonical projection requires taskId" }
        database.runInTransaction { enqueueProjection(event.eventId, taskId, event.recordedAt) }
    }

    fun pendingProjectionOutbox(nowMs: Long = System.currentTimeMillis(), limit: Int = DEFAULT_PAGE_SIZE) =
        dao.pendingProjectionOutbox(nowMs, limit.coerceIn(1, MAX_PAGE_SIZE))

    fun markProjectionDispatched(eventId: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        dao.markProjectionDispatched(eventId, nowMs) == 1

    fun recordProjectionFailure(
        eventId: String,
        nowMs: Long,
        nextAttemptAtMs: Long,
        safeErrorCode: String = DEFAULT_PROJECTION_ERROR,
    ): Boolean = dao.recordProjectionFailure(
        eventId = eventId,
        nowMs = nowMs,
        nextAttemptAtMs = nextAttemptAtMs,
        safeErrorCode = safeErrorCode.take(80),
    ) == 1

    fun allEvents(taskId: String): List<DurableTaskEventEntity> = dao.events(taskId)

    fun pageTask(taskId: String, after: TaskEventCursor? = null, limit: Int = DEFAULT_PAGE_SIZE): TaskEventPage =
        page(dao.canonicalEventsAfter(taskId, after?.sequence ?: 0L, after?.eventId.orEmpty(), bounded(limit)))

    fun pageRun(
        taskId: String,
        taskRunId: String,
        after: TaskEventCursor? = null,
        limit: Int = DEFAULT_PAGE_SIZE,
    ): TaskEventPage = page(
        dao.canonicalEventsForRunAfter(
            taskId, taskRunId, after?.sequence ?: 0L, after?.eventId.orEmpty(), bounded(limit),
        )
    )

    fun pageType(
        taskId: String,
        eventType: String,
        after: TaskEventCursor? = null,
        limit: Int = DEFAULT_PAGE_SIZE,
    ): TaskEventPage = page(
        dao.canonicalEventsOfTypeAfter(
            taskId, eventType, after?.sequence ?: 0L, after?.eventId.orEmpty(), bounded(limit),
        )
    )

    /** Time range is [fromInclusive, toExclusive]; sequence/eventId remains the stable page order. */
    fun pageTimeRange(
        taskId: String,
        fromInclusive: Long,
        toExclusive: Long,
        after: TaskEventCursor? = null,
        limit: Int = DEFAULT_PAGE_SIZE,
    ): TaskEventPage {
        require(fromInclusive >= 0L && toExclusive >= fromInclusive) { "Invalid event time range" }
        return page(dao.canonicalEventsInTimeRange(
            taskId, fromInclusive, toExclusive, after?.sequence ?: 0L, after?.eventId.orEmpty(), bounded(limit),
        ))
    }

    private fun enqueueProjection(eventId: String, taskId: String, createdAtMs: Long) {
        val inserted = dao.insertOutbox(
            DurableTaskOutboxEntity(
                eventId = eventId,
                taskId = taskId,
                command = DurableTaskOutboxEntity.COMMAND_PROJECT_CANONICAL_EVENT,
                createdAtMs = createdAtMs,
            ),
        )
        if (inserted == -1L) {
            val existing = dao.outboxEvent(eventId)
            check(existing?.let {
                it.taskId == taskId && it.command == DurableTaskOutboxEntity.COMMAND_PROJECT_CANONICAL_EVENT
            } == true) { "Outbox identity conflict for canonical event" }
        }
    }

    /** Updates the serialized aggregate and indexed columns through one optimistic write. */
    private fun applyTaskStatusTransition(event: CanonicalTaskEvent, statusName: String) {
        val taskId = checkNotNull(event.taskId)
        val row = dao.task(taskId) ?: error("Task disappeared during canonical append")
        val current = codec.decode(row.payloadJson).single()
        if (current.isTerminal) return
        if (current.currentRunId != null && event.taskRunId != null && current.currentRunId != event.taskRunId) return
        if (current.updatedAtMs > event.recordedAt) return

        val target = runCatching { DurableTaskStatus.valueOf(statusName) }.getOrNull()
            ?: error("Unsupported canonical task status")
        if (target == current.status) return
        val now = maxOf(current.updatedAtMs, event.recordedAt)
        val next = current.copy(
            status = target,
            updatedAtMs = now,
            stateVersion = current.stateVersion + 1L,
            startedAtMs = if (target == DurableTaskStatus.RUNNING && current.startedAtMs <= 0L) now else current.startedAtMs,
            finishedAtMs = if (target in TERMINAL_STATUSES) now else current.finishedAtMs,
        )
        val payload = codec.encode(listOf(next))
        val updated = dao.updateTask(
            taskId = taskId,
            status = next.status.name,
            ownerId = next.ownerId,
            projectId = next.projectId,
            queuedAtMs = next.queuedAtMs,
            updatedAtMs = next.updatedAtMs,
            newStateVersion = next.stateVersion,
            expectedStateVersion = current.stateVersion,
            payloadJson = payload,
            payloadSha256 = sha256(payload),
        )
        check(updated == 1) { "Canonical task status transition lost its stateVersion compare-and-set" }
    }

    private fun page(rows: List<DurableTaskEventEntity>): TaskEventPage {
        val events = rows.map { it.toCanonicalEvent() }
        val last = rows.lastOrNull()
        return TaskEventPage(events, last?.let { TaskEventCursor(it.sequence, it.eventId) })
    }

    private fun bounded(limit: Int) = limit.coerceIn(1, MAX_PAGE_SIZE)

    private fun sameLogicalEvent(left: CanonicalTaskEvent, right: CanonicalTaskEvent): Boolean {
        // The durable row uses `source=CANONICAL` as its journal discriminator.
        // That internal value must not be compared with the producer/source field
        // of a freshly submitted CanonicalTaskEvent.
        fun logical(event: CanonicalTaskEvent) = event.copy(
            sequence = null,
            source = CanonicalTaskEvent.SOURCE_UNSPECIFIED,
        )
        return logical(left) == logical(right)
    }

    private fun CanonicalTaskEvent.toEntity() = DurableTaskEventEntity(
        taskId = checkNotNull(taskId),
        eventId = eventId,
        sequence = checkNotNull(sequence),
        type = eventType.substringAfter('.').uppercase(),
        summary = payloadPreview.orEmpty().take(480),
        detail = payloadPreview.orEmpty().take(480),
        runId = taskRunId,
        stepId = stepId,
        recordedAtMs = recordedAt,
        source = DurableTaskEventEntity.SOURCE_CANONICAL,
        idempotencyKey = eventId,
        eventType = eventType,
        schemaVersion = schemaVersion,
        occurredAt = occurredAt,
        recordedAt = recordedAt,
        taskRunId = taskRunId,
        parentId = parentId,
        actionId = actionId,
        payloadRef = payloadRef,
        payloadPreview = payloadPreview,
        durability = com.airi.assistant.core.CanonicalEventType.durability(eventType).name,
        executionId = executionId,
        traceId = traceId,
        messageId = messageId,
        causationId = causationId,
        sourceSequence = sourceSequence,
    )

    private fun DurableTaskEventEntity.toCanonicalEvent() = CanonicalTaskEvent(
        eventId = eventId,
        schemaVersion = schemaVersion,
        eventType = eventType,
        taskId = taskId,
        taskRunId = taskRunId,
        stepId = stepId,
        executionId = executionId,
        traceId = traceId,
        messageId = messageId,
        parentId = parentId,
        causationId = causationId,
        actionId = actionId,
        sequence = sequence,
        occurredAt = occurredAt,
        recordedAt = recordedAt,
        payloadRef = payloadRef,
        payloadPreview = payloadPreview,
        source = source,
        sourceSequence = sourceSequence,
    )

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { byte -> "%02x".format(byte) }

    companion object {
        const val DEFAULT_PAGE_SIZE = 100
        const val MAX_PAGE_SIZE = 500
        private const val DEFAULT_PROJECTION_ERROR = "agent_run_projection_failed"
        private val TERMINAL_STATUSES = setOf(
            DurableTaskStatus.COMPLETED,
            DurableTaskStatus.FAILED,
            DurableTaskStatus.CANCELLED,
        )
    }
}
