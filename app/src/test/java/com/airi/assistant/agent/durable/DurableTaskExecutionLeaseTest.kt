package com.airi.assistant.agent.durable

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class DurableTaskExecutionLeaseTest {
    private fun task(id: String, project: String = "project-a", access: TaskResourceAccess = TaskResourceAccess.WRITE) =
        DurableTask(id = id, projectId = project, resourceAccess = access, title = id, description = "", agentId = "test", input = "")

    @Test fun exclusiveProjectWriterWaitsButReadOnlyRunCanShareProject() {
        val dir = Files.createTempDirectory("task-lease-test").toFile()
        val writer = assertIs<DurableTaskExecutionLease.Attempt.Acquired>(
            DurableTaskExecutionLease.tryAcquire(dir, task("writer"), "run-w", 2)
        ).lease
        try {
            val blockedWriter = DurableTaskExecutionLease.tryAcquire(dir, task("writer-2"), "run-w2", 2)
            assertEquals(TaskQueueWaitReason.PROJECT_RESOURCE_LOCK, assertIs<DurableTaskExecutionLease.Attempt.Waiting>(blockedWriter).reason)
            val reader = assertIs<DurableTaskExecutionLease.Attempt.Acquired>(
                DurableTaskExecutionLease.tryAcquire(dir, task("reader", access = TaskResourceAccess.READ_ONLY), "run-r", 2)
            ).lease
            reader.close()
        } finally { writer.close() }
    }

    @Test fun runSlotsAreProcessIndependentAndReleasedWithLease() {
        val dir = Files.createTempDirectory("task-slot-test").toFile()
        val first = assertIs<DurableTaskExecutionLease.Attempt.Acquired>(
            DurableTaskExecutionLease.tryAcquire(dir, task("one", project = "p1"), "r1", 1)
        ).lease
        try {
            val second = DurableTaskExecutionLease.tryAcquire(dir, task("two", project = "p2"), "r2", 1)
            assertEquals(TaskQueueWaitReason.CONCURRENCY_LIMIT, assertIs<DurableTaskExecutionLease.Attempt.Waiting>(second).reason)
        } finally { first.close() }
        assertIs<DurableTaskExecutionLease.Attempt.Acquired>(
            DurableTaskExecutionLease.tryAcquire(dir, task("two", project = "p2"), "r2", 1)
        ).lease.close()
    }

    @Test fun toolStepOfARunningTurnDoesNotWaitOnItsOwnProjectLockOrSlot() {
        val dir = Files.createTempDirectory("task-child-test").toFile()
        val chat = assertIs<DurableTaskExecutionLease.Attempt.Acquired>(
            DurableTaskExecutionLease.tryAcquire(dir, task("chat"), "r1", 1, reserveSlot = false)
        ).lease
        try {
            assertIs<DurableTaskExecutionLease.Attempt.Acquired>(
                DurableTaskExecutionLease.tryAcquire(
                    dir, task("tool"), "r2", 1, acquireProjectWriteLock = false, reserveSlot = false,
                )
            ).lease.close()
        } finally { chat.close() }
    }
}
