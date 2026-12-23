package com.airi.assistant.agent.loop

import org.junit.Assert.assertEquals
import org.junit.Test

class TaskRecitationTest {
    @Test fun shortLoopsAreUntouched() {
        assertEquals("r", TaskRecitation.append("r", "goal", listOf("a", "b"), listOf("a")))
    }

    @Test fun longLoopRestatesGoalAndSeparatesFailures() {
        val text = TaskRecitation.append("r", "build\nreport", listOf("a", "a", "b"), listOf("a", "a"))
        assertEquals(
            "r\n\n[AIRI task reminder]\nUser request: build report\nVerified tool calls: a x2\nFailed or unverified: b",
            text,
        )
    }
}
