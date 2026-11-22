package com.airi.core.tasks

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TaskContractsTest {
    @Test
    fun processRestartPausesRunningWorkWithoutChangingQueuedOrTerminalTasks() {
        val running = TaskSnapshot(
            taskId = "t-1",
            kind = "agent",
            status = TaskStatus.RUNNING,
            revision = 4,
            summary = "redacted summary",
            createdAtMillis = 10,
            updatedAtMillis = 20
        )

        val recovered = TaskRecoveryPolicy.onProcessRestart(running, 30)

        assertEquals(TaskStatus.PAUSED, recovered?.status)
        assertEquals(5, recovered?.revision)
        assertEquals(30, recovered?.updatedAtMillis)
        assertNull(TaskRecoveryPolicy.onProcessRestart(running.copy(status = TaskStatus.QUEUED), 30))
        assertNull(TaskRecoveryPolicy.onProcessRestart(running.copy(status = TaskStatus.SUCCEEDED), 30))
    }

    @Test
    fun eventAndCheckpointContractIsTypedAndVersioned() {
        val checkpoint = TaskCheckpoint(updatedAtMillis = 25, content = "{\"step\":2}")
        val event = TaskEvent("t-1:1", "t-1", 1, TaskEventType.CREATED, 10)

        assertEquals(TASK_CHECKPOINT_FORMAT_VERSION, checkpoint.formatVersion)
        assertEquals(TASK_SCHEMA_VERSION, TaskSnapshot(
            taskId = "t-1", kind = "agent", status = TaskStatus.QUEUED, revision = 0,
            summary = "summary", createdAtMillis = 10, updatedAtMillis = 10, checkpoint = checkpoint
        ).schemaVersion)
        assertEquals(TaskEventType.CREATED, event.type)
    }
}
