package com.airi.assistant.assistant

import com.airi.assistant.voice.realtime.RealtimeGate

/**
 * What the bar's conversation button starts. A live session needs a voice provider that offers one,
 * its key, and the person allowing the cloud. Every other setup talks in turns, so the button works
 * with whichever provider the person chose.
 */
internal enum class BarVoiceMode {
    LIVE,
    TURNS;

    companion object {
        fun choose(decision: RealtimeGate.Decision, cloudAllowed: Boolean): BarVoiceMode =
            if (cloudAllowed && decision == RealtimeGate.Decision.REALTIME) LIVE else TURNS
    }
}
