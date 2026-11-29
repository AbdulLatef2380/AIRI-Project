package com.airi.assistant.voice.realtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectBackoffTest {
    @Test fun doublesUpToTheCap() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L), (1..5).map { ReconnectBackoff.delayMs(it) })
        assertEquals(16_000L, ReconnectBackoff.delayMs(9))
    }

    @Test fun givesUpAfterTheLimit() {
        assertTrue(ReconnectBackoff.shouldRetry(5))
        assertFalse(ReconnectBackoff.shouldRetry(6))
    }
}
