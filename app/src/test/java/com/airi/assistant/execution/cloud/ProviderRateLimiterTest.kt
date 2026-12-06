package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.CloudProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderRateLimiterTest {
    @Test
    fun `first request is admitted immediately`() = runTest {
        val limiter = ProviderRateLimiter(clock = { testScheduler.currentTime })
        limiter.updateLimit(CloudProvider.GEMINI, requestsPerMinute = 1)

        assertEquals(0L, limiter.acquire(CloudProvider.GEMINI))
    }

    @Test
    fun `exhausted bucket waits for a replenished token`() = runTest {
        val limiter = ProviderRateLimiter(clock = { testScheduler.currentTime })
        limiter.updateLimit(CloudProvider.GEMINI, requestsPerMinute = 1)
        limiter.acquire(CloudProvider.GEMINI)

        val pending = async { limiter.acquire(CloudProvider.GEMINI) }
        testScheduler.runCurrent()
        assertTrue("second request must remain rate limited", !pending.isCompleted)

        advanceTimeBy(60_000L)
        assertEquals(60_000L, pending.await())
    }

    @Test
    fun `updated provider limit changes refill interval`() = runTest {
        val limiter = ProviderRateLimiter(clock = { testScheduler.currentTime })
        limiter.updateLimit(CloudProvider.GEMINI, requestsPerMinute = 1)
        limiter.acquire(CloudProvider.GEMINI)
        limiter.updateLimit(CloudProvider.GEMINI, requestsPerMinute = 60)

        val pending = async { limiter.acquire(CloudProvider.GEMINI) }
        testScheduler.runCurrent()
        advanceTimeBy(1_000L)

        assertEquals(1_000L, pending.await())
        assertEquals(60, limiter.configuredLimit(CloudProvider.GEMINI))
    }

    @Test
    fun `waiting acquisition respects coroutine cancellation`() = runTest {
        val limiter = ProviderRateLimiter(clock = { testScheduler.currentTime })
        limiter.updateLimit(CloudProvider.GEMINI, requestsPerMinute = 1)
        limiter.acquire(CloudProvider.GEMINI)

        val pending = async { limiter.acquire(CloudProvider.GEMINI) }
        testScheduler.runCurrent()
        pending.cancelAndJoin()
        assertTrue(pending.isCancelled)
    }
}
