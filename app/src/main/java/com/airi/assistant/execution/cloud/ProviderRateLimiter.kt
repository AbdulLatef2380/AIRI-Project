package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.CloudProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.EnumMap
import kotlin.math.ceil

/**
 * Process-wide provider limiter shared by agent and nested tool requests.
 *
 * The bucket is deliberately conservative: it limits request starts, not tokens, and never
 * converts a provider quota error into a retry. Values can be refreshed from remote configuration
 * through [updateLimit]. Waiting is cancellable and observable by callers through the returned
 * delay, while no provider credentials or prompt content are retained.
 */
class ProviderRateLimiter(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Bucket(var limitPerMinute: Int, var tokens: Double, var lastRefillMs: Long)

    private val lock = Any()
    private val buckets = EnumMap<CloudProvider, Bucket>(CloudProvider::class.java)

    suspend fun acquire(provider: CloudProvider, permits: Int = 1): Long {
        require(permits > 0)
        var waited = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val waitMs = synchronized(lock) { reserve(provider, permits) }
            if (waitMs <= 0L) return waited
            val bounded = waitMs.coerceAtMost(MAX_SLEEP_MS)
            delay(bounded)
            waited += bounded
        }
    }

    fun updateLimit(provider: CloudProvider, requestsPerMinute: Int) {
        require(requestsPerMinute > 0)
        synchronized(lock) {
            val now = clock()
            val old = buckets[provider]
            refill(old, now)
            buckets[provider] = (old ?: Bucket(requestsPerMinute, requestsPerMinute.toDouble(), now)).also {
                it.limitPerMinute = requestsPerMinute
                it.tokens = it.tokens.coerceAtMost(requestsPerMinute.toDouble())
            }
        }
    }

    fun configuredLimit(provider: CloudProvider): Int = synchronized(lock) {
        buckets[provider]?.limitPerMinute ?: defaultLimit(provider)
    }

    private fun reserve(provider: CloudProvider, permits: Int): Long {
        val now = clock()
        val bucket = buckets.getOrPut(provider) {
            val limit = defaultLimit(provider)
            Bucket(limit, limit.toDouble(), now)
        }
        refill(bucket, now)
        if (bucket.tokens >= permits) {
            bucket.tokens -= permits
            return 0L
        }
        val missing = permits - bucket.tokens
        return ceil(missing * MILLIS_PER_MINUTE / bucket.limitPerMinute).toLong().coerceAtLeast(1L)
    }

    private fun refill(bucket: Bucket?, now: Long) {
        if (bucket == null) return
        val elapsed = (now - bucket.lastRefillMs).coerceAtLeast(0L)
        if (elapsed == 0L) return
        bucket.tokens = (bucket.tokens + elapsed.toDouble() * bucket.limitPerMinute / MILLIS_PER_MINUTE)
            .coerceAtMost(bucket.limitPerMinute.toDouble())
        bucket.lastRefillMs = now
    }

    companion object {
        private const val MILLIS_PER_MINUTE = 60_000L
        private const val MAX_SLEEP_MS = 60_000L
        private fun defaultLimit(provider: CloudProvider): Int = when (provider) {
            CloudProvider.GEMINI -> 30
            CloudProvider.OPENAI -> 60
            CloudProvider.ANTHROPIC -> 50
            CloudProvider.OPENROUTER -> 30
            else -> 30
        }
        val shared: ProviderRateLimiter by lazy { ProviderRateLimiter() }
    }
}
