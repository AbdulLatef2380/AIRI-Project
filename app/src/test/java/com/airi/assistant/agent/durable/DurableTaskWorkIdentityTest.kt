package com.airi.assistant.agent.durable

import com.airi.assistant.domain.background.BackgroundWorkNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DurableTaskWorkIdentityTest {
    @Test
    fun uniqueWorkIsScopedToTaskAndRunAndStableAcrossRetries() {
        val taskId = "task-1"
        val first = BackgroundWorkNames.durableTask(taskId, "run-1")
        val retry = BackgroundWorkNames.durableTask(taskId, "run-1")
        val nextRun = BackgroundWorkNames.durableTask(taskId, "run-2")
        val otherTask = BackgroundWorkNames.durableTask("task-2", "run-1")

        assertEquals(first, retry)
        assertNotEquals(first, nextRun)
        assertNotEquals(first, otherTask)
        assertEquals("durable_task_owner_task-1", BackgroundWorkNames.durableTaskTag(taskId))
    }

    @Test
    fun taskConstraintsAreProjectedWithoutDroppingEitherRequirement() {
        val base = DurableTask(title = "test", description = "test", agentId = "test", input = "test")
        val both = DurableTaskWorkPolicy.constraints(base.copy(requiresNetwork = true, requiresCharging = true))
        val neither = DurableTaskWorkPolicy.constraints(base)

        assertTrue(both.requiresNetwork)
        assertTrue(both.requiresCharging)
        assertFalse(neither.requiresNetwork)
        assertFalse(neither.requiresCharging)
    }
}
