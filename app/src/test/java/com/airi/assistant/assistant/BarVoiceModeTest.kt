package com.airi.assistant.assistant

import com.airi.assistant.voice.realtime.RealtimeGate
import org.junit.Assert.assertEquals
import org.junit.Test

class BarVoiceModeTest {
    @Test fun liveNeedsBothAReadyProviderAndTheCloudSwitch() {
        assertEquals(BarVoiceMode.LIVE, BarVoiceMode.choose(RealtimeGate.Decision.REALTIME, cloudAllowed = true))
        assertEquals(BarVoiceMode.TURNS, BarVoiceMode.choose(RealtimeGate.Decision.REALTIME, cloudAllowed = false))
    }

    @Test fun everyOtherSetupTalksInTurns() {
        RealtimeGate.Decision.values().filter { it != RealtimeGate.Decision.REALTIME }.forEach {
            assertEquals(BarVoiceMode.TURNS, BarVoiceMode.choose(it, cloudAllowed = true))
        }
    }
}
