package com.airi.assistant.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** P2 / F4: a slow canonical writer must never cause lost events. */
class AgentEventBusDurableQueueTest {
    @Before @After fun reset() = AgentEventBus.resetDurableQueueForTests()

    private fun event(sequence: Long) = AgentEvent(
        eventId = "event-$sequence",
        executionId = "exec-1",
        sessionId = "session-1",
        sequence = sequence,
        timestampMs = sequence,
        type = AgentEvent.Type.LIFECYCLE,
        title = "event $sequence",
        taskId = "task-1",
    )

    @Test fun fiveThousandEventsReachASlowWriterInOrderWithoutGaps() = runBlocking {
        repeat(5_000) { AgentEventBus.emit(event(it.toLong())) }
        val received = withTimeout(20_000) {
            AgentEventBus.durableEvents
                .onEach { if (it.sequence % 500L == 0L) delay(1) }
                .take(5_000)
                .toList()
        }
        assertEquals((0L until 5_000L).toList(), received.map { it.sequence })
        assertEquals(0L, AgentEventBus.droppedDurableCount)
        assertEquals(0, AgentEventBus.durableBacklog)
    }

    @Test fun liveBufferMayOverflowButTheDurableQueueKeepsEverythingBeyondItsCapacity() = runBlocking {
        // 2,000 events is far beyond the 512-slot live buffer.
        repeat(2_000) { AgentEventBus.emit(event(it.toLong())) }
        assertEquals(2_000, AgentEventBus.durableBacklog)
        val received = withTimeout(10_000) { AgentEventBus.durableEvents.take(2_000).toList() }
        assertEquals(2_000, received.size)
        assertEquals(0L, AgentEventBus.droppedDurableCount)
    }

    @Test fun clearingTheLiveSnapshotDoesNotDiscardQueuedDurableEvents() = runBlocking {
        repeat(10) { AgentEventBus.emit(event(it.toLong())) }
        AgentEventBus.clear()
        assertEquals(10, AgentEventBus.durableBacklog)
        val received = withTimeout(5_000) { AgentEventBus.durableEvents.take(10).toList() }
        assertEquals(10, received.size)
    }
}
