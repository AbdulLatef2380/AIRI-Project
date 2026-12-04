package com.airi.assistant.memory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionHistoryPolicyTest {
    @Test
    fun emptyDraftIsNotVisibleInHistory() {
        assertFalse(SessionHistoryPolicy.isVisible(0))
    }

    @Test
    fun aSessionWithAUserOrAssistantTurnIsVisible() {
        assertTrue(SessionHistoryPolicy.isVisible(1))
        assertTrue(SessionHistoryPolicy.isVisible(2))
    }
}
