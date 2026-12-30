package com.airi.assistant.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoskWakeEngineTest {
    private fun heard(text: String, confidence: Float = 1f) = text.split(' ').map { it to confidence }

    @Test fun wholePhraseWakes() {
        assertTrue(VoskWakeEngine.matches(heard("ok airy"), 0.6f))
        assertTrue(VoskWakeEngine.matches(heard("[unk] hey airy"), 0.6f))
    }

    @Test fun partOfThePhraseDoesNot() {
        assertFalse(VoskWakeEngine.matches(heard("ok"), 0.6f))
        assertFalse(VoskWakeEngine.matches(heard("airy [unk]"), 0.6f))
    }

    @Test fun sensitivityDecidesDoubtfulAudio() {
        assertFalse(VoskWakeEngine.matches(heard("ok airy", 0.6f), WakeWordSensitivityPolicy.MIN))
        assertTrue(VoskWakeEngine.matches(heard("ok airy", 0.6f), WakeWordSensitivityPolicy.MAX))
    }
}
