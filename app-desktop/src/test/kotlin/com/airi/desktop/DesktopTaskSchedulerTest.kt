package com.airi.desktop

import com.airi.core.tasks.TaskCheckpoint
import com.airi.core.tasks.TaskEvent
import com.airi.core.tasks.TaskEventAppendResult
import com.airi.core.tasks.TaskEventType
import com.airi.core.tasks.TaskSnapshot
import com.airi.core.tasks.TaskStatus
import java.nio.file.Files
import java.sql.DriverManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopTaskSchedulerTest {
    @Test
    fun createsVersionedSchemaAndCanReopenReadTaskAndEvents() {
        val db = Files.createTempDirectory("airi-task-store").resolve("tasks.sqlite")
        val first = SQLiteDesktopTaskStore(db)
        val queued = task("reopen")
        val created = event(queued.taskId, 1, TaskEventType.CREATED)

        assertTrue(first.create(queued, created))
        first.close()

        DriverManager.getConnection("jdbc:sqlite:${db.toAbsolutePath()}").use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("PRAGMA user_version").use { rows ->
                    assertTrue(rows.next())
                    assertEquals(SQLiteDesktopTaskStore.SCHEMA_VERSION, rows.getInt(1))
                }
                statement.executeQuery("PRAGMA foreign_key_list(desktop_task_events)").use { rows -> assertTrue(rows.next()) }
                statement.executeQuery("SELECT name FROM sqlite_master WHERE type='index' AND name='index_desktop_tasks_status_created'").use { rows -> assertTrue(rows.next()) }
            }
        }

        val reopened = SQLiteDesktopTaskStore(db)
        assertEquals(queued, reopened.get(queued.taskId))
        assertEquals(listOf(created), reopened.events(queued.taskId))
        reopened.close()
    }

    @Test
    fun mutationsAreTransactionalCasAndEventsAreOrderedAndIdempotent() {
        val store = SQLiteDesktopTaskStore(Files.createTempDirectory("airi-task-cas").resolve("tasks.sqlite"))
        val queued = task("cas")
        val created = event(queued.taskId, 1, TaskEventType.CREATED)
        assertTrue(store.create(queued, created))

        val started = event(queued.taskId, 2, TaskEventType.STARTED)
        val running = queued.copy(status = TaskStatus.RUNNING, revision = 1, updatedAtMillis = 2)
        assertTrue(store.compareAndSet(running, 0, started))
        assertEquals(TaskEventAppendResult.DUPLICATE, store.appendEvent(started))
        assertEquals(TaskEventAppendResult.OUT_OF_ORDER, store.appendEvent(event(queued.taskId, 4, TaskEventType.PAUSED)))

        val invalidEvent = event(queued.taskId, 4, TaskEventType.PAUSED)
        val proposed = running.copy(status = TaskStatus.PAUSED, revision = 2, updatedAtMillis = 3)
        assertFalse(store.compareAndSet(proposed, 1, invalidEvent))
        assertEquals(running, store.get(queued.taskId), "failed event append must roll back snapshot update")
        assertFalse(store.compareAndSet(proposed.copy(revision = 1), 0))
        assertEquals(listOf(created, started), store.events(queued.taskId))
        store.close()
    }

    @Test
    fun startupPausesRunningTaskWithoutCallingRunnerAndLeavesQueueWhenNoRunner() {
        val db = Files.createTempDirectory("airi-task-recovery").resolve("tasks.sqlite")
        val store = SQLiteDesktopTaskStore(db)
        val queued = task("queued")
        assertTrue(store.create(queued, event(queued.taskId, 1, TaskEventType.CREATED)))
        val runningQueued = task("was-running").copy(status = TaskStatus.QUEUED)
        assertTrue(store.create(runningQueued, event(runningQueued.taskId, 1, TaskEventType.CREATED)))
        val running = runningQueued.copy(status = TaskStatus.RUNNING, revision = 1, updatedAtMillis = 2)
        assertTrue(store.compareAndSet(running, 0, event(running.taskId, 2, TaskEventType.STARTED)))
        store.close()

        val reopened = SQLiteDesktopTaskStore(db)
        val scheduler = DesktopTaskScheduler(reopened, runner = null)
        scheduler.start()

        assertEquals(TaskStatus.PAUSED, reopened.get(running.taskId)?.status)
        assertEquals(TaskEventType.RECOVERED_PAUSED, reopened.events(running.taskId).last().type)
        assertEquals(TaskStatus.QUEUED, reopened.get(queued.taskId)?.status)
        scheduler.shutdown()
    }

    @Test
    fun queuedTaskIsClaimedAndRunOnlyOnceWhenRunnerIsInstalled() {
        val store = SQLiteDesktopTaskStore(Files.createTempDirectory("airi-task-once").resolve("tasks.sqlite"))
        val started = CountDownLatch(1)
        val runs = AtomicInteger()
        val scheduler = DesktopTaskScheduler(store, DesktopTaskRunner { _, _, _ ->
            runs.incrementAndGet()
            started.countDown()
            TaskRunResult.SUCCEEDED
        })
        assertTrue(scheduler.enqueue(task("once")))
        scheduler.start()
        scheduler.start()

        assertTrue(started.await(2, TimeUnit.SECONDS))
        awaitStatus(store, "once", TaskStatus.SUCCEEDED)
        assertEquals(1, runs.get())
        assertEquals(listOf(TaskEventType.CREATED, TaskEventType.STARTED, TaskEventType.SUCCEEDED), store.events("once").map { it.type })
        scheduler.shutdown()
    }

    @Test
    fun gracefulShutdownPersistsCheckpointPausesTaskAndClosesStore() {
        val db = Files.createTempDirectory("airi-task-shutdown").resolve("tasks.sqlite")
        val store = SQLiteDesktopTaskStore(db)
        val running = CountDownLatch(1)
        val scheduler = DesktopTaskScheduler(store, DesktopTaskRunner { _, cancellation, save ->
            save(TaskCheckpoint(updatedAtMillis = 10, content = "{\"progress\":1}"))
            running.countDown()
            while (!cancellation.isCancellationRequested) Thread.sleep(5)
            TaskRunResult.PAUSED
        })
        assertTrue(scheduler.enqueue(task("shutdown")))
        scheduler.start()
        assertTrue(running.await(2, TimeUnit.SECONDS))

        val result = scheduler.shutdown(timeoutMillis = 1_000)

        assertTrue(result.completedWithinTimeout)
        assertEquals(1, result.pausedTaskCount)
        val reopened = SQLiteDesktopTaskStore(db)
        assertEquals(TaskStatus.PAUSED, reopened.get("shutdown")?.status)
        assertEquals("{\"progress\":1}", reopened.get("shutdown")?.checkpoint?.content)
        reopened.close()
        assertFailsWith<IllegalStateException> { store.get("shutdown") }
    }

    @Test
    fun timedOutShutdownInterruptsUncooperativeRunnerAndStillClosesStore() {
        val db = Files.createTempDirectory("airi-task-timeout").resolve("tasks.sqlite")
        val store = SQLiteDesktopTaskStore(db)
        val running = CountDownLatch(1)
        val neverReleased = CountDownLatch(1)
        val interrupted = CountDownLatch(1)
        val scheduler = DesktopTaskScheduler(store, DesktopTaskRunner { _, _, _ ->
            running.countDown()
            try {
                neverReleased.await()
            } catch (error: InterruptedException) {
                interrupted.countDown()
                throw error
            }
            TaskRunResult.SUCCEEDED
        })
        assertTrue(scheduler.enqueue(task("timeout")))
        scheduler.start()
        assertTrue(running.await(2, TimeUnit.SECONDS))

        val result = scheduler.shutdown(timeoutMillis = 10)

        assertFalse(result.completedWithinTimeout)
        assertTrue(interrupted.await(1, TimeUnit.SECONDS))
        assertTrue(result.pausedTaskCount >= 0)
        val reopened = SQLiteDesktopTaskStore(db)
        assertEquals(TaskStatus.PAUSED, reopened.get("timeout")?.status)
        reopened.close()
        assertFailsWith<IllegalStateException> { store.get("timeout") }
        neverReleased.countDown()
    }

    private fun awaitStatus(store: SQLiteDesktopTaskStore, taskId: String, expected: TaskStatus) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (System.nanoTime() < deadline) {
            if (store.get(taskId)?.status == expected) return
            Thread.sleep(5)
        }
        assertEquals(expected, store.get(taskId)?.status)
    }

    private fun task(id: String) = TaskSnapshot(
        taskId = id,
        kind = "agent",
        status = TaskStatus.QUEUED,
        revision = 0,
        summary = "redacted task summary",
        createdAtMillis = 1,
        updatedAtMillis = 1
    )

    private fun event(taskId: String, sequence: Long, type: TaskEventType) = TaskEvent(
        eventId = "$taskId:${type.name.lowercase()}-$sequence",
        taskId = taskId,
        sequence = sequence,
        type = type,
        occurredAtMillis = sequence
    )
}
