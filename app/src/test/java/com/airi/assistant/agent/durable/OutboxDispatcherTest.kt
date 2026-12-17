package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboxDispatcherTest {
    private fun task(id: String) = DurableTask(
        id = id,
        title = "Outbox fixture",
        description = "test",
        agentId = "agent",
        input = "test",
    )

    private fun command(taskId: String) = DurableTaskOutboxEntity(
        eventId = "event-$taskId",
        taskId = taskId,
        taskRunId = "$taskId-run-1",
        stepId = "step-1",
        command = DurableTaskOutboxEntity.COMMAND_SCHEDULE_TASK,
        operationType = "EXECUTE_STEP",
        workKey = DurableTaskWorkIdentity.key(taskId, "$taskId-run-1", "step-1", "EXECUTE_STEP"),
        createdAtMs = 1L,
    )

    @Test
    fun successfulEnqueueIsMarkedOnlyAfterEnqueueReturns() {
        val task = task("task-1")
        val event = command(task.id)
        var pending = listOf(event)
        val enqueued = mutableListOf<String>()
        val marked = mutableListOf<String>()

        val dispatcher = OutboxDispatcher(
            pending = { pending },
            taskFor = { task },
            enqueue = { _, row -> enqueued += row.workKey },
            markDispatched = { id, _ -> marked += id; pending = emptyList(); true },
            recordFailure = { _, _, _, _ -> error("must not record failure") },
            now = { 2L },
        )

        val result = dispatcher.drain()
        assertEquals(1, result.dispatched)
        assertEquals(listOf(event.workKey), enqueued)
        assertEquals(listOf(event.eventId), marked)
    }

    @Test
    fun failedEnqueueLeavesCommandPendingAndSchedulesBackoff() {
        val task = task("task-2")
        val event = command(task.id)
        var recorded: List<Any> = emptyList()
        var marked = false

        val dispatcher = OutboxDispatcher(
            pending = { listOf(event) },
            taskFor = { task },
            enqueue = { _, _ -> error("workmanager_unavailable") },
            markDispatched = { _, _ -> marked = true; true },
            recordFailure = { id, at, next, code -> recorded = listOf(id, at, next, code) ; 1 },
            now = { 2_000L },
        )

        val result = dispatcher.drain()
        assertEquals(0, result.dispatched)
        assertEquals(1, result.failures)
        assertTrue(result.nextAttemptAtMs!! > 2_000L)
        assertEquals(false, marked)
        assertEquals(event.eventId, recorded[0])
        assertTrue((recorded[2] as Long) > recorded[1] as Long)
    }
}
