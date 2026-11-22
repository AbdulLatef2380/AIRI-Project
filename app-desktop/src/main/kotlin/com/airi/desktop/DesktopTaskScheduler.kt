package com.airi.desktop

import com.airi.core.tasks.TaskCheckpoint
import com.airi.core.tasks.TaskEvent
import com.airi.core.tasks.TaskEventType
import com.airi.core.tasks.TaskRecoveryPolicy
import com.airi.core.tasks.TaskSnapshot
import com.airi.core.tasks.TaskStatus
import com.airi.core.tasks.TaskStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Injectable execution boundary. A scheduler never invents model execution or replays checkpoints. */
fun interface DesktopTaskRunner {
    fun run(task: TaskSnapshot, cancellation: TaskCancellation, saveCheckpoint: (TaskCheckpoint) -> Unit): TaskRunResult
}

enum class TaskRunResult { SUCCEEDED, FAILED, PAUSED }

class TaskCancellation internal constructor() {
    private val requested = AtomicBoolean(false)
    val isCancellationRequested: Boolean get() = requested.get()
    internal fun request() { requested.set(true) }
}

data class DesktopSchedulerShutdownResult(
    val completedWithinTimeout: Boolean,
    val interrupted: Boolean,
    val pausedTaskCount: Int
)

/**
 * One-process scheduler. It is intentionally not a daemon: closing the desktop process stops work.
 * Queued work is left queued unless a pluggable runner is present; RUNNING work is paused on restart.
 */
class DesktopTaskScheduler(
    private val store: TaskStore,
    private val runner: DesktopTaskRunner? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val executor: java.util.concurrent.ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "airi-desktop-task-scheduler").apply { isDaemon = true }
    }
) {
    private val lock = Any()
    private val scheduledTaskIds = mutableSetOf<String>()
    private val activeCancellations = mutableMapOf<String, TaskCancellation>()
    @Volatile private var admissionStopped = false
    private var started = false
    private var shutdownResult: DesktopSchedulerShutdownResult? = null

    /** Idempotent startup reconciliation; no RUNNING task is resumed or replayed. */
    fun start() = synchronized(lock) {
        check(!admissionStopped) { "Scheduler is shut down" }
        if (started) return@synchronized
        started = true
        store.list(TaskStatus.RUNNING).forEach(::pauseRecoveredTask)
        if (runner != null) store.list(TaskStatus.QUEUED).forEach(::claimAndSubmit)
    }

    /** Persist a new queued task. It is scheduled only after start and only when a runner exists. */
    fun enqueue(snapshot: TaskSnapshot): Boolean = synchronized(lock) {
        if (admissionStopped) return@synchronized false
        require(snapshot.status == TaskStatus.QUEUED && snapshot.revision == 0L)
        val created = store.create(
            snapshot,
            TaskEvent("${snapshot.taskId}:created", snapshot.taskId, 1, TaskEventType.CREATED, snapshot.createdAtMillis)
        )
        if (created && started && runner != null) store.get(snapshot.taskId)?.let(::claimAndSubmit)
        created
    }

    /**
     * Stop admission, request cooperative cancellation, wait a bounded time, persist RUNNING as
     * PAUSED with its last checkpoint, then close executor and store. A timed-out runner is
     * interrupted best-effort; shutdown does not claim that arbitrary side effects were cancelled.
     */
    fun shutdown(timeoutMillis: Long = DEFAULT_SHUTDOWN_TIMEOUT_MILLIS): DesktopSchedulerShutdownResult {
        require(timeoutMillis >= 0)
        synchronized(lock) {
            shutdownResult?.let { return it }
            admissionStopped = true
            activeCancellations.forEach { (taskId, cancellation) ->
                cancellation.request()
                val current = store.get(taskId)
                if (current?.status == TaskStatus.RUNNING) {
                    val next = current.copy(revision = current.revision + 1, updatedAtMillis = now(current))
                    store.compareAndSet(next, current.revision, nextEvent(next, TaskEventType.CANCEL_REQUESTED))
                }
            }
        }

        executor.shutdown()
        var completed = false
        var interrupted = false
        try {
            completed = executor.awaitTermination(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            interrupted = true
        }
        if (!completed) executor.shutdownNow()

        var paused = 0
        synchronized(lock) {
            store.list(TaskStatus.RUNNING).forEach { current ->
                val next = current.copy(status = TaskStatus.PAUSED, revision = current.revision + 1, updatedAtMillis = now(current))
                if (store.compareAndSet(next, current.revision, nextEvent(next, TaskEventType.PAUSED))) paused++
            }
            activeCancellations.clear()
            runCatching { store.close() }
            val result = DesktopSchedulerShutdownResult(completed, interrupted, paused)
            shutdownResult = result
        }
        if (interrupted) Thread.currentThread().interrupt()
        return shutdownResult!!
    }

    private fun pauseRecoveredTask(snapshot: TaskSnapshot) {
        val recovered = TaskRecoveryPolicy.onProcessRestart(snapshot, clock()) ?: return
        store.compareAndSet(recovered, snapshot.revision, nextEvent(recovered, TaskEventType.RECOVERED_PAUSED))
    }

    private fun claimAndSubmit(queued: TaskSnapshot) {
        if (admissionStopped || runner == null || queued.status != TaskStatus.QUEUED) return
        if (queued.taskId in scheduledTaskIds) return
        val running = queued.copy(status = TaskStatus.RUNNING, revision = queued.revision + 1, updatedAtMillis = now(queued))
        if (!store.compareAndSet(running, queued.revision, nextEvent(running, TaskEventType.STARTED))) return
        scheduledTaskIds += queued.taskId
        val cancellation = TaskCancellation()
        activeCancellations[queued.taskId] = cancellation
        try {
            executor.execute { execute(running, cancellation) }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            activeCancellations.remove(queued.taskId)
            val latest = store.get(queued.taskId)
            if (latest?.status == TaskStatus.RUNNING) {
                val paused = latest.copy(status = TaskStatus.PAUSED, revision = latest.revision + 1, updatedAtMillis = now(latest))
                store.compareAndSet(paused, latest.revision, nextEvent(paused, TaskEventType.PAUSED))
            }
        }
    }

    private fun execute(task: TaskSnapshot, cancellation: TaskCancellation) {
        val result = try {
            runner!!.run(task, cancellation) { checkpoint -> persistCheckpoint(task.taskId, checkpoint) }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            TaskRunResult.PAUSED
        } catch (_: Exception) {
            TaskRunResult.FAILED
        }
        synchronized(lock) {
            activeCancellations.remove(task.taskId)
            if (admissionStopped) return
            val current = store.get(task.taskId) ?: return
            if (current.status != TaskStatus.RUNNING) return
            val status = if (cancellation.isCancellationRequested) TaskStatus.PAUSED else when (result) {
                TaskRunResult.SUCCEEDED -> TaskStatus.SUCCEEDED
                TaskRunResult.FAILED -> TaskStatus.FAILED
                TaskRunResult.PAUSED -> TaskStatus.PAUSED
            }
            val eventType = when (status) {
                TaskStatus.SUCCEEDED -> TaskEventType.SUCCEEDED
                TaskStatus.FAILED -> TaskEventType.FAILED
                else -> TaskEventType.PAUSED
            }
            val next = current.copy(status = status, revision = current.revision + 1, updatedAtMillis = now(current))
            store.compareAndSet(next, current.revision, nextEvent(next, eventType))
        }
    }

    private fun persistCheckpoint(taskId: String, checkpoint: TaskCheckpoint) = synchronized(lock) {
        if (admissionStopped) return@synchronized
        val current = store.get(taskId) ?: return@synchronized
        if (current.status != TaskStatus.RUNNING) return@synchronized
        val next = current.copy(
            checkpoint = checkpoint,
            revision = current.revision + 1,
            updatedAtMillis = maxOf(current.updatedAtMillis, checkpoint.updatedAtMillis)
        )
        store.compareAndSet(next, current.revision, nextEvent(next, TaskEventType.CHECKPOINT_SAVED))
    }

    private fun nextEvent(snapshot: TaskSnapshot, type: TaskEventType): TaskEvent {
        val sequence = (store.events(snapshot.taskId).lastOrNull()?.sequence ?: 0L) + 1L
        val suffix = type.name.lowercase() + "-" + snapshot.revision
        return TaskEvent("${snapshot.taskId}:$suffix", snapshot.taskId, sequence, type, snapshot.updatedAtMillis)
    }

    private fun now(snapshot: TaskSnapshot): Long = maxOf(snapshot.updatedAtMillis, clock())

    companion object {
        const val DEFAULT_SHUTDOWN_TIMEOUT_MILLIS: Long = 2_000L
    }
}
