package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.cloud.ProviderCircuitBreaker.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audit 4.4: a failing provider is skipped instead of hammered; other providers are unaffected. */
class ProviderCircuitBreakerTest {

    private var now = 1_000_000L
    private fun breaker() = ProviderCircuitBreaker(
        failureThreshold = 3, baseCooldownMs = 30_000L, maxCooldownMs = 300_000L,
        probeTimeoutMs = 90_000L, clock = { now },
    )
    private val p = CloudProvider.OPENAI

    @Test
    fun staysClosedBelowThreshold() {
        val b = breaker()
        repeat(2) { b.recordFailure(p, CloudErrorType.SERVER_ERROR) }
        assertEquals(State.CLOSED, b.state(p))
        assertTrue(b.tryAcquire(p))
    }

    @Test
    fun opensAfterThresholdAndSkipsUntilCooldownEnds() {
        val b = breaker()
        repeat(3) { b.recordFailure(p, CloudErrorType.TIMEOUT) }
        assertEquals(State.OPEN, b.state(p))
        assertFalse(b.tryAcquire(p))
        assertFalse(b.canAttempt(p))
        now += 29_999L
        assertFalse(b.tryAcquire(p))
        now += 1L
        assertEquals(State.HALF_OPEN, b.state(p))
    }

    @Test
    fun halfOpenAllowsExactlyOneProbe() {
        val b = breaker()
        repeat(3) { b.recordFailure(p, CloudErrorType.SERVER_ERROR) }
        now += 30_000L
        assertTrue(b.tryAcquire(p))
        assertFalse("second caller must wait for the probe", b.tryAcquire(p))
    }

    @Test
    fun successfulProbeClosesTheCircuit() {
        val b = breaker()
        repeat(3) { b.recordFailure(p, CloudErrorType.SERVER_ERROR) }
        now += 30_000L
        assertTrue(b.tryAcquire(p))
        b.recordSuccess(p)
        assertEquals(State.CLOSED, b.state(p))
        assertTrue(b.tryAcquire(p))
    }

    @Test
    fun failedProbeReopensWithDoubledCooldown() {
        val b = breaker()
        repeat(3) { b.recordFailure(p, CloudErrorType.SERVER_ERROR) }
        now += 30_000L
        assertTrue(b.tryAcquire(p))
        b.recordFailure(p, CloudErrorType.SERVER_ERROR)
        assertEquals(State.OPEN, b.state(p))
        assertEquals(60_000L, b.remainingCooldownMs(p))
    }

    @Test
    fun cooldownIsCapped() {
        val b = breaker()
        repeat(3) { b.recordFailure(p, CloudErrorType.SERVER_ERROR) }
        repeat(10) {
            now += 400_000L
            assertTrue(b.tryAcquire(p))
            b.recordFailure(p, CloudErrorType.SERVER_ERROR)
        }
        assertTrue(b.remainingCooldownMs(p) <= 300_000L)
    }

    @Test
    fun rateLimitWithRetryAfterOpensImmediatelyForThatLong() {
        val b = breaker()
        b.recordFailure(p, CloudErrorType.RATE_LIMITED, retryAfterMs = 45_000L)
        assertEquals(State.OPEN, b.state(p))
        assertEquals(45_000L, b.remainingCooldownMs(p))
    }

    @Test
    fun retryAfterIsBoundedByMaxCooldown() {
        val b = breaker()
        b.recordFailure(p, CloudErrorType.RATE_LIMITED, retryAfterMs = 3_600_000L)
        assertEquals(300_000L, b.remainingCooldownMs(p))
    }

    @Test
    fun requestAndAccountErrorsNeverOpenTheCircuit() {
        val b = breaker()
        val neutral = listOf(
            CloudErrorType.UNAUTHORIZED, CloudErrorType.QUOTA_EXCEEDED, CloudErrorType.INVALID_REQUEST,
            CloudErrorType.CONTEXT_LENGTH, CloudErrorType.CONTENT_FILTERED, CloudErrorType.CANCELLED,
            CloudErrorType.MODEL_NOT_FOUND,
        )
        repeat(5) { neutral.forEach { b.recordFailure(p, it) } }
        assertEquals(State.CLOSED, b.state(p))
    }

    @Test
    fun successResetsConsecutiveFailureCount() {
        val b = breaker()
        repeat(2) { b.recordFailure(p, CloudErrorType.SERVER_ERROR) }
        b.recordSuccess(p)
        repeat(2) { b.recordFailure(p, CloudErrorType.SERVER_ERROR) }
        assertEquals(State.CLOSED, b.state(p))
    }

    @Test
    fun providersAreIndependent() {
        val b = breaker()
        repeat(3) { b.recordFailure(CloudProvider.OPENAI, CloudErrorType.SERVER_ERROR) }
        assertFalse(b.canAttempt(CloudProvider.OPENAI))
        assertTrue(b.canAttempt(CloudProvider.GEMINI))
    }

    @Test
    fun abandonedProbeDoesNotBlockForever() {
        val b = breaker()
        repeat(3) { b.recordFailure(p, CloudErrorType.SERVER_ERROR) }
        now += 30_000L
        assertTrue(b.tryAcquire(p))   // probe taken, caller never reports back
        now += 90_000L
        assertTrue(b.tryAcquire(p))   // probe slot expires
    }

    @Test
    fun releaseGivesBackTheProbeWithoutJudging() {
        val b = breaker()
        repeat(3) { b.recordFailure(p, CloudErrorType.SERVER_ERROR) }
        now += 30_000L
        assertTrue(b.tryAcquire(p))
        b.release(p)
        assertEquals(State.HALF_OPEN, b.state(p))
        assertTrue(b.tryAcquire(p))
    }

    @Test
    fun networkClassIsSubsetOfCountedFailures() {
        CloudErrorType.entries.filter(ProviderCircuitBreaker::isNetworkClass).forEach {
            assertTrue(ProviderCircuitBreaker.countsAgainstProvider(it))
        }
    }
}
