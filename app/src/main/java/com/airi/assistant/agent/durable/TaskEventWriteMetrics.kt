package com.airi.assistant.agent.durable

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Process-wide counters for the canonical event writer. A rejected event used to be ignored without a
 * trace (unknown task id, invalid event, id conflict, invalid parent). Every outcome is now counted under a
 * stable name such as `inserted`, `duplicate` or `rejected_unknown_task_id`, so a gap in history is visible.
 */
class TaskEventWriteMetrics {
    private val counters = ConcurrentHashMap<String, AtomicLong>()
    @Volatile private var lastRejection: String? = null

    fun record(name: String) {
        counters.computeIfAbsent(name) { AtomicLong() }.incrementAndGet()
    }

    /** Counts a rejection under `rejected_<reason>`; detail after ':' is dropped so names stay low-cardinality. */
    fun rejected(reason: String, eventId: String?) {
        val name = "rejected_" + reason.substringBefore(':').ifBlank { "unknown" }
        record(name)
        lastRejection = "$name event=${eventId?.take(64) ?: "none"}"
    }

    fun count(name: String): Long = counters[name]?.get() ?: 0L

    fun snapshot(): Map<String, Long> = counters.entries.associate { it.key to it.value.get() }

    fun totalRejected(): Long = counters.entries.filter { it.key.startsWith("rejected_") }.sumOf { it.value.get() }

    fun lastRejectionSample(): String? = lastRejection

    fun clear() {
        counters.clear()
        lastRejection = null
    }

    companion object {
        val shared = TaskEventWriteMetrics()
    }
}
