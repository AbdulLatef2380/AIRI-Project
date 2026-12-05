package com.airi.assistant.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationExecutionCoordinatorTest {
    @Test
    fun dispatchPassesCommandUntilCoordinatorIsClosed() {
        val commands = mutableListOf<ConversationExecutionCoordinator.Command>()
        var teardownCalls = 0
        val coordinator = ConversationExecutionCoordinator(
            execute = { command -> commands += command; true },
            cancelExecution = {},
            teardown = { teardownCalls++ },
        )

        assertTrue(coordinator.dispatch(ConversationExecutionCoordinator.Command("hello", true)))
        coordinator.closeOnce()
        coordinator.closeOnce()
        assertFalse(coordinator.dispatch(ConversationExecutionCoordinator.Command("late", false)))

        assertEquals(listOf("hello"), commands.map { it.input })
        assertEquals(1, teardownCalls)
    }

    @Test
    fun cancelRunsOnlyBeforeCloseAndCloseDoesNotCancelAgain() {
        val clearFlags = mutableListOf<Boolean>()
        var teardownCalls = 0
        val coordinator = ConversationExecutionCoordinator(
            execute = { true },
            cancelExecution = { clearFlags += it },
            teardown = { teardownCalls++ },
        )

        assertTrue(coordinator.cancel(clearQueuedRequest = false))
        coordinator.closeOnce()
        assertFalse(coordinator.cancel(clearQueuedRequest = true))

        assertEquals(listOf(false), clearFlags)
        assertEquals(1, teardownCalls)
    }

    @Test
    fun dispatchStopDispatchRoutesSecondCommandAfterCancellation() {
        val events = mutableListOf<String>()
        val commands = mutableListOf<String>()
        val coordinator = ConversationExecutionCoordinator(
            execute = { command ->
                commands += command.input
                events += "dispatch:${command.input}"
                true
            },
            cancelExecution = { clearQueued -> events += "stop:$clearQueued" },
            teardown = { events += "teardown" },
        )

        assertTrue(coordinator.dispatch(ConversationExecutionCoordinator.Command("first", false)))
        assertTrue(coordinator.cancel(clearQueuedRequest = true))
        assertTrue(coordinator.dispatch(ConversationExecutionCoordinator.Command("second", false)))

        assertEquals(listOf("first", "second"), commands)
        assertEquals(listOf("dispatch:first", "stop:true", "dispatch:second"), events)
    }
}
