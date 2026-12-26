package com.airi.assistant.voice.realtime

import com.airi.assistant.voice.realtime.RealtimeGate.Decision
import kotlin.test.Test
import kotlin.test.assertEquals

class RealtimeGateTest {
    @Test
    fun cloudStartsOnlyWithSelectionKeyAndNetworkAllowed() {
        assertEquals(Decision.LOCAL, RealtimeGate.decide("LOCAL", hasKey = true, localOnly = false))
        assertEquals(Decision.LOCAL, RealtimeGate.decide(null, hasKey = true, localOnly = false))
        assertEquals(Decision.BLOCKED_LOCAL_ONLY, RealtimeGate.decide("OPENAI", hasKey = true, localOnly = true))
        assertEquals(Decision.MISSING_KEY, RealtimeGate.decide("GEMINI", hasKey = false, localOnly = false))
        assertEquals(Decision.REALTIME, RealtimeGate.decide("GEMINI", hasKey = true, localOnly = false))
    }
}
