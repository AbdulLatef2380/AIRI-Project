package com.airi.assistant.agent.durable

import java.io.Closeable
import java.io.File

/** Atomic, cross-process execution reservation. OS file locks are released on process death. */
class DurableTaskExecutionLease private constructor(
    private val slot: ProjectResourceLock?,
    private val project: ProjectResourceLock?,
) : Closeable {
    override fun close() {
        try {
            project?.close()
        } finally {
            slot?.close()
        }
    }

    sealed interface Attempt {
        data class Acquired(val lease: DurableTaskExecutionLease) : Attempt
        data class Waiting(val reason: TaskQueueWaitReason) : Attempt
    }

    companion object {
        /**
         * Reserves one of [maxConcurrentRuns] process-independent slots, then (when
         * requested) an exclusive project lock. Acquisitions are non-blocking and
         * rollback the slot if the resource lock is unavailable.
         */
        fun tryAcquire(
            directory: File,
            task: DurableTask,
            runId: String,
            maxConcurrentRuns: Int,
            acquireProjectWriteLock: Boolean = true,
            /** False for work that does not compete for a background run slot. */
            reserveSlot: Boolean = true,
        ): Attempt {
            require(maxConcurrentRuns > 0)
            var slot: ProjectResourceLock? = null
            for (index in 0 until if (reserveSlot) maxConcurrentRuns else 0) {
                slot = ProjectResourceLock.tryAcquire(
                    File(directory, "execution-slots"),
                    projectId = "airi-execution-slot-$index",
                    taskId = task.id,
                    runId = runId,
                )
                if (slot != null) break
            }
            if (reserveSlot && slot == null) return Attempt.Waiting(TaskQueueWaitReason.CONCURRENCY_LIMIT)
            val reservedSlot = slot
            if (acquireProjectWriteLock && task.resourceAccess == TaskResourceAccess.WRITE && !task.projectId.isNullOrBlank()) {
                val projectLock = try {
                    ProjectResourceLock.tryAcquire(
                        directory,
                        projectId = task.projectId,
                        taskId = task.id,
                        runId = runId,
                    )
                } catch (error: Throwable) {
                    reservedSlot?.close()
                    throw error
                }
                if (projectLock == null) {
                    reservedSlot?.close()
                    return Attempt.Waiting(TaskQueueWaitReason.PROJECT_RESOURCE_LOCK)
                }
                return Attempt.Acquired(DurableTaskExecutionLease(reservedSlot, projectLock))
            }
            return Attempt.Acquired(DurableTaskExecutionLease(reservedSlot, null))
        }
    }
}

/** Safe UI-visible reason a nonterminal queued task has not begun a run. */
enum class TaskQueueWaitReason {
    CONCURRENCY_LIMIT,
    PROJECT_RESOURCE_LOCK,
    FEATURE_ROLLOUT_DISABLED,
    HIGHER_PRIORITY_TASK,
}

enum class TaskResourceAccess {
    /** Default conservatively protects legacy/project tasks until proven read-only. */
    WRITE,
    READ_ONLY,
}
