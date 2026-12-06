package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.CloudProvider

/**
 * Per-provider circuit breaker (audit 4.4).
 *
 * `SkillCircuitBreaker` protects custom skills; this one protects the cloud model providers so a
 * provider that is rate-limiting or down is not hammered by every retry of every request, and the
 * failover chain skips it immediately instead of paying a full timeout first.
 *
 * States: CLOSED (normal) -> OPEN (skipped until the cooldown ends) -> HALF_OPEN (exactly one
 * probe request is allowed) -> CLOSED on success, or OPEN again with a doubled cooldown on failure.
 *
 * Only transient provider-side failures count ([countsAgainstProvider]). Authentication, quota,
 * invalid-request and cancellation outcomes never open the circuit: they describe the request or
 * the account, not the provider's health.
 *
 * Pure Kotlin with an injectable clock so it runs as a plain JVM unit test.
 */
class ProviderCircuitBreaker(
    private val failureThreshold: Int = DEFAULT_FAILURE_THRESHOLD,
    private val baseCooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val maxCooldownMs: Long = MAX_COOLDOWN_MS,
    private val probeTimeoutMs: Long = PROBE_TIMEOUT_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class State { CLOSED, OPEN, HALF_OPEN }

    private class Entry {
        var consecutiveFailures = 0
        var openedAtMs = 0L
        var cooldownMs = 0L
        var reopenCount = 0
        var probeInFlightSinceMs = 0L // 0 = no probe in flight
        var open = false
    }

    private val lock = Any()
    private val entries = HashMap<CloudProvider, Entry>()

    /** Read-only view; never reserves the half-open probe. */
    fun state(provider: CloudProvider): State = synchronized(lock) {
        val e = entries[provider] ?: return State.CLOSED
        stateOf(e)
    }

    /** True when a request to [provider] would be allowed right now. Does not reserve the probe. */
    fun canAttempt(provider: CloudProvider): Boolean = synchronized(lock) {
        val e = entries[provider] ?: return true
        when (stateOf(e)) {
            State.CLOSED -> true
            State.OPEN -> false
            State.HALF_OPEN -> !probeActive(e)
        }
    }

    /**
     * Ask permission to send a request. In HALF_OPEN the first caller gets the probe slot and any
     * concurrent caller is refused. Every `true` MUST be followed by [recordSuccess],
     * [recordFailure] or [release].
     */
    fun tryAcquire(provider: CloudProvider): Boolean = synchronized(lock) {
        val e = entries[provider] ?: return true
        when (stateOf(e)) {
            State.CLOSED -> true
            State.OPEN -> false
            State.HALF_OPEN -> {
                if (probeActive(e)) false else { e.probeInFlightSinceMs = clock(); true }
            }
        }
    }

    fun remainingCooldownMs(provider: CloudProvider): Long = synchronized(lock) {
        val e = entries[provider] ?: return 0L
        if (!e.open) return 0L
        (e.openedAtMs + e.cooldownMs - clock()).coerceAtLeast(0L)
    }

    fun recordSuccess(provider: CloudProvider) = synchronized(lock) {
        entries.remove(provider)
        Unit
    }

    /**
     * Record a failure. [retryAfterMs] is the provider's own Retry-After advice; a rate-limit that
     * carries it opens the circuit immediately for at least that long (bounded by the max cooldown).
     */
    fun recordFailure(provider: CloudProvider, type: CloudErrorType, retryAfterMs: Long? = null) {
        if (!countsAgainstProvider(type)) {
            release(provider)
            return
        }
        synchronized(lock) {
            val e = entries.getOrPut(provider) { Entry() }
            val wasHalfOpen = stateOf(e) == State.HALF_OPEN
            e.probeInFlightSinceMs = 0L
            e.consecutiveFailures++
            val advised = retryAfterMs?.takeIf { it > 0 }
            val tripNow = wasHalfOpen ||
                e.consecutiveFailures >= failureThreshold ||
                (type == CloudErrorType.RATE_LIMITED && advised != null)
            if (!tripNow) return
            if (wasHalfOpen) e.reopenCount++ else if (!e.open) e.reopenCount = 0
            val backoff = baseCooldownMs * (1L shl e.reopenCount.coerceAtMost(6))
            e.cooldownMs = maxOf(backoff, advised ?: 0L).coerceAtMost(maxCooldownMs)
            e.openedAtMs = clock()
            e.open = true
        }
    }

    /** Give back a probe slot without judging the provider (cancellation, permanent request errors). */
    fun release(provider: CloudProvider) = synchronized(lock) {
        entries[provider]?.probeInFlightSinceMs = 0L
        Unit
    }

    fun reset() = synchronized(lock) { entries.clear() }

    private fun stateOf(e: Entry): State = when {
        !e.open -> State.CLOSED
        clock() - e.openedAtMs < e.cooldownMs -> State.OPEN
        else -> State.HALF_OPEN
    }

    /** A probe whose caller vanished (process pressure, lost coroutine) must not block the provider forever. */
    private fun probeActive(e: Entry): Boolean =
        e.probeInFlightSinceMs != 0L && clock() - e.probeInFlightSinceMs < probeTimeoutMs

    companion object {
        const val DEFAULT_FAILURE_THRESHOLD = 3
        const val DEFAULT_COOLDOWN_MS = 30_000L
        const val MAX_COOLDOWN_MS = 5 * 60_000L
        const val PROBE_TIMEOUT_MS = 90_000L

        /** Process-wide breaker shared by every [com.airi.assistant.execution.backend.CloudBackend]. */
        val shared: ProviderCircuitBreaker by lazy { ProviderCircuitBreaker() }

        fun countsAgainstProvider(type: CloudErrorType): Boolean = when (type) {
            CloudErrorType.RATE_LIMITED,
            CloudErrorType.SERVER_ERROR,
            CloudErrorType.TEMPORARY_OVERLOAD,
            CloudErrorType.PROVIDER_OVERLOADED,
            CloudErrorType.TIMEOUT,
            CloudErrorType.CONNECTION_LOST,
            CloudErrorType.NETWORK_INTERRUPTION -> true
            else -> false
        }

        /** Failures that may simply mean the device lost its network rather than the provider being down. */
        fun isNetworkClass(type: CloudErrorType): Boolean = when (type) {
            CloudErrorType.TIMEOUT,
            CloudErrorType.CONNECTION_LOST,
            CloudErrorType.NETWORK_INTERRUPTION -> true
            else -> false
        }
    }
}
