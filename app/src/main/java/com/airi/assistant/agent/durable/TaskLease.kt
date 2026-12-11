package com.airi.assistant.agent.durable

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import com.airi.assistant.memory.AiriDatabase
import java.util.UUID

/** Durable lease protecting one task/run/step from concurrent workers. */
@Entity(
    tableName = "durable_task_leases",
    primaryKeys = ["taskId", "taskRunId", "stepId"],
    foreignKeys = [ForeignKey(
        entity = DurableTaskEntity::class,
        parentColumns = ["taskId"],
        childColumns = ["taskId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["expiresAt"]), Index(value = ["leaseId"], unique = true)],
)
data class DurableTaskLeaseEntity(
    val taskId: String,
    val taskRunId: String,
    val stepId: String,
    val leaseId: String,
    val ownerId: String,
    val leaseEpoch: Long,
    val claimedAt: Long,
    val expiresAt: Long,
    val heartbeatAt: Long,
    val stateVersion: Long,
)

class TaskLeaseCoordinator(private val database: AiriDatabase) {
    fun claim(taskId: String, taskRunId: String, stepId: String, ownerId: String, stateVersion: Long, nowMs: Long = System.currentTimeMillis(), ttlMs: Long = 60_000L): DurableTaskLeaseEntity? {
        val dao = database.durableTaskDao()
        var result: DurableTaskLeaseEntity? = null
        database.runInTransaction {
            val task = dao.task(taskId) ?: return@runInTransaction
            if (task.stateVersion != stateVersion || dao.assertTaskStateVersion(taskId, stateVersion) != 1) return@runInTransaction
            val current = dao.lease(taskId, taskRunId, stepId)
            if (current != null && current.expiresAt > nowMs) return@runInTransaction
            current?.let { dao.releaseLease(taskId, taskRunId, stepId, it.leaseId, nowMs) }
            result = DurableTaskLeaseEntity(taskId, taskRunId, stepId, UUID.randomUUID().toString(), ownerId,
                (current?.leaseEpoch ?: 0L) + 1L, nowMs, nowMs + ttlMs, nowMs, stateVersion)
            dao.insertLease(result!!)
        }
        return result
    }

    fun heartbeat(lease: DurableTaskLeaseEntity, nowMs: Long = System.currentTimeMillis(), ttlMs: Long = 60_000L): Boolean =
        database.durableTaskDao().heartbeatLease(lease.taskId, lease.taskRunId, lease.stepId, lease.leaseId, lease.leaseEpoch, lease.stateVersion, nowMs, nowMs + ttlMs, nowMs) == 1

    fun release(lease: DurableTaskLeaseEntity): Boolean =
        database.durableTaskDao().releaseLease(lease.taskId, lease.taskRunId, lease.stepId, lease.leaseId, Long.MAX_VALUE) == 1
}
