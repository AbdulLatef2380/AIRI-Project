package com.airi.assistant.execution.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audit 4.4: Retry-After is a lower bound for the retry delay. */
class RetryPolicyRetryAfterTest {

    @Test
    fun retryAfterRaisesTheDelay() {
        repeat(20) {
            assertTrue(RetryPolicy.computeDelay(attempt = 0, retryAfterMs = 12_000L) >= 12_000L)
        }
    }

    @Test
    fun withoutRetryAfterTheBackoffStaysWithinJitterBounds() {
        repeat(50) {
            val d = RetryPolicy.computeDelay(attempt = 0)
            assertTrue(d in 750L..1_250L)
        }
    }

    @Test
    fun failureCarriesRetryAfterThroughTheMapper() {
        val mapped = CloudErrorMapper.map(429, "{\"error\":{\"message\":\"slow down\"}}", retryAfterHeader = "7")
        assertEquals(7_000L, mapped.retryAfterMs)
    }
}
