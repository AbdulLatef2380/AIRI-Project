package com.airi.assistant.agent.durable

/** Stable WorkManager identity; it is never derived from an opaque payload. */
object DurableTaskWorkIdentity {
    fun key(taskId: String, taskRunId: String, stepId: String, operationType: String): String {
        require(taskId.isNotBlank()) { "taskId must not be blank" }
        require(operationType.isNotBlank()) { "operationType must not be blank" }
        return listOf(taskId, taskRunId, stepId, operationType)
            .joinToString("|") { it.trim().replace("|", "%7C") }
    }
}

data class OutboxDispatchSummary(
    val inspected: Int,
    val dispatched: Int,
    val deferred: Int,
    val failures: Int,
    val nextAttemptAtMs: Long? = null,
)

/**
 * Dispatches committed commands only. The database row remains PENDING until
 * enqueueUniqueWork returns successfully; a failed enqueue is retryable and is
 * never treated as proof that work was accepted.
 */
class OutboxDispatcher(
    private val pending: (Long) -> List<DurableTaskOutboxEntity>,
    private val taskFor: (String) -> DurableTask?,
    private val enqueue: (DurableTask, DurableTaskOutboxEntity) -> Unit,
    private val markDispatched: (String, Long) -> Boolean,
    private val recordFailure: (String, Long, Long, String) -> Int,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    fun drain(): OutboxDispatchSummary {
        val nowMs = now()
        val events = pending(nowMs).sortedWith(
            compareByDescending<DurableTaskOutboxEntity> { taskFor(it.taskId)?.priority ?: DurableTaskSchedulingPolicy.DEFAULT_PRIORITY }
                .thenBy { it.createdAtMs }
                .thenBy { it.eventId },
        )
        var dispatched = 0
        var deferred = 0
        var failures = 0
        var nextAttempt: Long? = null
        events.forEach { event ->
            val task = taskFor(event.taskId)
            if (task == null || task.status != DurableTaskStatus.QUEUED || task.isTerminal) {
                deferred++
                return@forEach
            }
            runCatching { enqueue(task, event) }
                .onSuccess {
                    if (markDispatched(event.eventId, now())) dispatched++ else deferred++
                }
                .onFailure { error ->
                    failures++
                    val retryAt = now() + retryDelayMs(event.attemptCount)
                    recordFailure(event.eventId, now(), retryAt, error.safeCode())
                    nextAttempt = minOf(nextAttempt ?: retryAt, retryAt)
                }
        }
        return OutboxDispatchSummary(events.size, dispatched, deferred, failures, nextAttempt)
    }

    private fun retryDelayMs(attemptCount: Int): Long {
        val exponent = attemptCount.coerceIn(0, 8)
        return (1_000L shl exponent).coerceAtMost(5 * 60_000L)
    }

    private fun Throwable.safeCode(): String =
        "${this::class.simpleName ?: "dispatch_failure"}:${message.orEmpty()}"
            .replace(Regex("[^A-Za-z0-9_.:-]"), "_")
            .take(120)
}
