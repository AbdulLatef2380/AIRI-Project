package com.airi.assistant.core

/** Time each execution has spent waiting on the user, so it is never counted as tool work. */
object ApprovalClock {
    private const val MAX_EXECUTIONS = 32
    private const val OPEN = -1L
    private val waits = LinkedHashMap<String, MutableList<LongArray>>()

    @Synchronized
    fun begin(executionId: String, nowMs: Long = System.currentTimeMillis()) {
        waits.getOrPut(executionId) { mutableListOf() }.add(longArrayOf(nowMs, OPEN))
        while (waits.size > MAX_EXECUTIONS) waits.remove(waits.keys.first())
    }

    @Synchronized
    fun end(executionId: String, nowMs: Long = System.currentTimeMillis()) {
        waits[executionId]?.lastOrNull { it[1] == OPEN }?.let { it[1] = nowMs }
    }

    /** Waiting that overlaps [fromMs]..[toMs]; a wait still open runs to [toMs]. */
    @Synchronized
    fun waitedBetween(executionId: String, fromMs: Long, toMs: Long): Long =
        waits[executionId].orEmpty().sumOf { (start, stop) ->
            (minOf(if (stop == OPEN) toMs else stop, toMs) - maxOf(start, fromMs)).coerceAtLeast(0L)
        }

    fun total(executionId: String, nowMs: Long = System.currentTimeMillis()): Long =
        waitedBetween(executionId, 0L, nowMs)

    suspend fun <T> timed(executionId: String, block: suspend () -> T): T {
        begin(executionId)
        return try {
            block()
        } finally {
            end(executionId)
        }
    }
}
