package com.airi.assistant.agent.durable

/** Deterministic scheduler rules shared by durable task dispatch and JVM tests. */
object DurableTaskSchedulingPolicy {
    fun order(tasks: Iterable<DurableTask>): List<DurableTask> = tasks.sortedWith(
        compareByDescending<DurableTask> { it.priority }.thenBy { it.queuedAtMs }.thenBy { it.id }
    )

    fun mayStart(runningCount: Int, concurrencyLimit: Int): Boolean =
        concurrencyLimit > 0 && runningCount < concurrencyLimit

    const val DEFAULT_PRIORITY = 0
    const val CONCURRENCY_LIMIT = 2
}
