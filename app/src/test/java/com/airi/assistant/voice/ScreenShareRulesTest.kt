package com.airi.assistant.voice

import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.PrivacyLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScreenShareRulesTest {
    @Test
    fun onlyTheExplicitPerformanceLevelLetsPicturesLeave() {
        assertFalse(ScreenSharePolicy.allowed(PrivacyLevel.MAXIMUM, ExecutionMode.HYBRID))
        assertFalse(ScreenSharePolicy.allowed(PrivacyLevel.BALANCED, ExecutionMode.HYBRID))
        assertTrue(ScreenSharePolicy.allowed(PrivacyLevel.PERFORMANCE, ExecutionMode.HYBRID))
        assertFalse(ScreenSharePolicy.allowed(PrivacyLevel.PERFORMANCE, ExecutionMode.LOCAL_ONLY))
    }

    @Test
    fun aChangedScreenWaitsOneSecondAndAStillOneTen() {
        val pacer = ScreenFramePacer()
        assertTrue(pacer.shouldSend(1, 0L))
        pacer.sent(1, 0L)
        assertFalse(pacer.shouldSend(2, 999L))
        assertTrue(pacer.shouldSend(2, 1_000L))
        assertFalse(pacer.shouldSend(1, 9_999L))
        assertTrue(pacer.shouldSend(1, 10_000L))
    }

    @Test
    fun aPictureThatDidNotLeaveIsTriedAgain() {
        val pacer = ScreenFramePacer()
        assertTrue(pacer.shouldSend(1, 0L))
        assertTrue(pacer.shouldSend(1, 5L))
    }

    @Test
    fun captureKeepsTheShapeWithACappedLongSide() {
        assertEquals(576 to 1280, ScreenFramePacer.captureSize(1080, 2400))
        assertEquals(1280 to 576, ScreenFramePacer.captureSize(2400, 1080))
        assertEquals(720 to 1200, ScreenFramePacer.captureSize(720, 1200))
    }
}
