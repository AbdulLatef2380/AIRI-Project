package com.airi.assistant.agent.durable

import com.airi.assistant.core.CanonicalTaskEvent
import com.airi.assistant.memory.AiriDatabase

/** Public persistence boundary for the durable canonical event journal. */
class TaskEventRepository(private val database: AiriDatabase) {
    private val dao get() = database.durableTaskDao()

    sealed interface AppendResult {
        data class Inserted(val event: CanonicalTaskEvent) : AppendResult
        data class Duplicate(val event: CanonicalTaskEvent) : AppendResult
        data class Conflict(val eventId: String) : AppendResult
    }

    fun append(event: CanonicalTaskEvent, taskStatus: String? = null): AppendResult {
        require(event.taskId != null) { "Canonical durable events require taskId" }
        var result: AppendResult? = null
        database.runInTransaction {
            val existing = dao.eventById(event.eventId)
            if (existing != null) {
                result = if (existing.taskId == event.taskId &&
                    existing.eventType == event.eventType &&
                    existing.taskRunId == event.taskRunId &&
                    existing.actionId == event.actionId &&
                    existing.payloadPreview == event.payloadPreview &&
                    existing.occurredAt == event.occurredAt
                ) AppendResult.Duplicate(event.copy(sequence = existing.sequence))
                else AppendResult.Conflict(event.eventId)
                return@runInTransaction
            }
            val sequence = dao.maxEventSequence(event.taskId) + 1L
            val stored = event.copy(sequence = sequence)
            val row = DurableTaskEventEntity(
                taskId = checkNotNull(stored.taskId),
                eventId = stored.eventId,
                sequence = sequence,
                type = stored.eventType.substringAfter('.').uppercase(),
                summary = stored.payloadPreview.orEmpty().take(480),
                detail = stored.payloadPreview.orEmpty().take(480),
                runId = stored.taskRunId,
                stepId = stored.stepId,
                recordedAtMs = stored.recordedAt,
                source = DurableTaskEventEntity.SOURCE_CANONICAL,
                idempotencyKey = stored.eventId,
                eventType = stored.eventType,
                schemaVersion = stored.schemaVersion,
                occurredAt = stored.occurredAt,
                recordedAt = stored.recordedAt,
                taskRunId = stored.taskRunId,
                parentId = stored.parentId,
                actionId = stored.actionId,
                payloadRef = stored.payloadRef,
                payloadPreview = stored.payloadPreview,
                durability = com.airi.assistant.core.CanonicalEventType.durability(stored.eventType).name,
            )
            if (dao.insertCanonicalEvent(row) == -1L) {
                result = dao.eventById(event.eventId)?.let { existingRow ->
                    if (existingRow.taskId == event.taskId) AppendResult.Duplicate(stored.copy(sequence = existingRow.sequence))
                    else AppendResult.Conflict(event.eventId)
                } ?: AppendResult.Conflict(event.eventId)
            } else {
                if (taskStatus != null) {
                    dao.transitionTaskStatus(checkNotNull(event.taskId), taskStatus, event.recordedAt)
                }
                result = AppendResult.Inserted(stored)
            }
        }
        return checkNotNull(result)
    }

    fun events(taskId: String): List<DurableTaskEventEntity> = dao.events(taskId)

    fun taskExists(taskId: String): Boolean = dao.task(taskId) != null

    fun transitionTaskStatus(taskId: String, status: String, updatedAtMs: Long): Boolean =
        dao.transitionTaskStatus(taskId, status, updatedAtMs) == 1
}
