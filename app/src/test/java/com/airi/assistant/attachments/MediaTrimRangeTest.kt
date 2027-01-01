package com.airi.assistant.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTrimRangeTest {
    @Test
    fun theEndNeverPassesTheFileAndAnUnknownLengthKeepsTheRequest() {
        assertEquals(MediaTrimRange(2_000_000, 10_000_000), MediaTrimRange.of(2_000, 60_000, 10_000))
        assertEquals(MediaTrimRange(0, 5_000_000), MediaTrimRange.of(0, 5_000, null))
        assertEquals(MediaTrimRange(0, Long.MAX_VALUE), MediaTrimRange.of(0, null, 0))
    }

    @Test
    fun anEmptyRangeIsRefused() {
        assertTrue(runCatching { MediaTrimRange.of(10_000, null, 10_000) }.isFailure)
        assertTrue(runCatching { MediaTrimRange.of(5_000, 5_000, 60_000) }.isFailure)
    }
}
