package com.airi.assistant.agent.durable

import com.airi.assistant.core.CanonicalEventType
import com.airi.assistant.core.CanonicalTaskEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM acceptance contracts for the canonical event boundary. Device-only Room checks live in DurableTaskRoomStoreTest. */
class Phase7CanonicalEventContractTest {
    @Test
    fun canonicalTaskRunEventCarriesStableIdentityAndReadableSchema() {
        val event = event("event-1", "task.run_started", taskRunId = "run-1")

        assertTrue(event.eventId.isNotBlank())
        assertEquals(CanonicalTaskEvent.CURRENT_SCHEMA_VERSION, event.schemaVersion)
        assertEquals(emptyList<Any>(), event.validate())
        assertEquals("task-1", event.taskId)
        assertEquals("run-1", event.taskRunId)
        assertEquals(1L, event.sequence)
    }

    @Test
    fun taskRunEventWithoutRunIdentityIsRejected() {
        val violations = event("event-missing-run", "task.run_started").validate()

        assertTrue(violations.contains(com.airi.assistant.core.CanonicalEventViolation.TASK_RUN_ID_REQUIRED))
    }

    @Test
    fun taskSequenceIsStrictlyIncreasingAndEventIdsRemainUnique() {
        val events = (1L..4L).map { sequence ->
            event("event-$sequence", "task.event_recorded", sequence = sequence)
        }

        assertEquals(events.size, events.map { it.eventId }.toSet().size)
        assertTrue(events.zipWithNext().all { (left, right) -> right.sequence!! > left.sequence!! })
        assertTrue(events.all { it.validate().isEmpty() })
    }

    @Test
    fun invalidParentMetadataDoesNotBreakDurableProjection() {
        val row = DurableTaskEventEntity(
            taskId = "task-1",
            eventId = "event-1",
            sequence = 0L,
            type = TaskTimelineEventType.TASK_REGISTERED.name,
            summary = "registered",
            detail = "",
            runId = null,
            stepId = null,
            recordedAtMs = 1L,
            idempotencyKey = "event-1",
            eventType = "task.task_registered",
            parentId = "not a valid identity with spaces",
        )

        val projection = DurableTaskEventProjection.rebuild(listOf(row))

        assertEquals(1, projection.size)
        assertEquals(TaskTimelineEventType.TASK_REGISTERED, projection.single().type)
    }

    @Test
    fun duplicateIdempotencyKeysAreRejectedBeforeProjection() {
        val first = row(0L, "event-1", "same-key")
        val duplicate = row(1L, "event-2", "same-key")

        assertTrue(runCatching { DurableTaskEventProjection.rebuild(listOf(first, duplicate)) }.isFailure)
    }

    @Test
    fun legacyReadableSchemaIsAcceptedButFutureSchemaIsRejected() {
        val legacy = event("legacy-1", CanonicalEventType.INTENT_RESOLVED, schemaVersion = 1)
        val future = legacy.copy(schemaVersion = CanonicalTaskEvent.CURRENT_SCHEMA_VERSION + 1)

        assertFalse(legacy.validate().contains(com.airi.assistant.core.CanonicalEventViolation.UNSUPPORTED_SCHEMA_VERSION))
        assertTrue(future.validate().contains(com.airi.assistant.core.CanonicalEventViolation.UNSUPPORTED_SCHEMA_VERSION))
    }

    private fun event(
        id: String,
        type: String,
        taskRunId: String? = null,
        sequence: Long = 1L,
        schemaVersion: Int = CanonicalTaskEvent.CURRENT_SCHEMA_VERSION,
    ) = CanonicalTaskEvent(
        eventId = id,
        schemaVersion = schemaVersion,
        eventType = type,
        taskId = "task-1",
        taskRunId = taskRunId,
        sequence = sequence,
        occurredAt = sequence,
        recordedAt = sequence,
    )

    private fun row(sequence: Long, eventId: String, key: String) = DurableTaskEventEntity(
        taskId = "task-1",
        eventId = eventId,
        sequence = sequence,
        type = TaskTimelineEventType.TASK_REGISTERED.name,
        summary = eventId,
        detail = "",
        runId = null,
        stepId = null,
        recordedAtMs = sequence,
        idempotencyKey = key,
    )
}
