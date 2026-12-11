package com.airi.assistant.agent.durable

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskCommandTest {
    @Test
    fun startNewMissionRequiresMessageAndSessionOwnershipContext() {
        assertTrue(TaskCommandPolicy.validate(TaskCommand.StartNewMission(42L, "session-a")))
        assertFalse(TaskCommandPolicy.validate(TaskCommand.StartNewMission(0L, "session-a")))
        assertFalse(TaskCommandPolicy.validate(TaskCommand.StartNewMission(42L, "")))
    }

    @Test
    fun continueRequiresTaskAndNonNegativeObservedVersion() {
        assertTrue(TaskCommandPolicy.validate(TaskCommand.ContinueExistingTask("task-a", 7L, "checkpoint-a")))
        assertTrue(TaskCommandPolicy.validate(TaskCommand.ContinueExistingTask("task-a", 0L, null)))
        assertFalse(TaskCommandPolicy.validate(TaskCommand.ContinueExistingTask("", 7L, null)))
        assertFalse(TaskCommandPolicy.validate(TaskCommand.ContinueExistingTask("task-a", -1L, null)))
    }
}
