package com.airi.assistant.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RealtimeUxTest {
    @Test
    fun failureReasonsMapToActionableProblems() {
        assertEquals(RealtimeProblem.KEY_REJECTED, RealtimeProblem.from("HTTP 401"))
        assertEquals(RealtimeProblem.NETWORK, RealtimeProblem.from("connection_lost"))
        assertEquals(RealtimeProblem.MICROPHONE, RealtimeProblem.from("microphone_busy"))
        assertEquals(RealtimeProblem.INTERRUPTED, RealtimeProblem.from("microphone_taken"))
        assertEquals(RealtimeProblem.UNKNOWN, RealtimeProblem.from("something_else"))
    }

    @Test
    fun audioLevelStaysInRange() {
        assertEquals(0f, AudioLevel.of(ShortArray(320)))
        assertEquals(1f, AudioLevel.of(ShortArray(320) { Short.MAX_VALUE }))
        assertTrue(AudioLevel.of(ShortArray(320) { 1_000 }) in 0.1f..0.9f)
    }
}
