package com.airi.assistant.voice.realtime

/** Capped exponential backoff for realtime voice reconnects (audit 10.7). */
object ReconnectBackoff {
    const val MAX_ATTEMPTS = 5
    private const val BASE_MS = 1_000L
    private const val CAP_MS = 16_000L

    /** Delay before reconnect attempt [attempt] (1-based): 1s, 2s, 4s, 8s, 16s; plus up to [jitterMs]. */
    fun delayMs(attempt: Int, jitterMs: Long = 0L): Long {
        val exp = (attempt - 1).coerceIn(0, 10)
        return (BASE_MS shl exp).coerceAtMost(CAP_MS) + jitterMs.coerceAtLeast(0L)
    }

    fun shouldRetry(attempt: Int): Boolean = attempt in 1..MAX_ATTEMPTS
}
