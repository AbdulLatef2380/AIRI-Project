package com.airi.assistant.voice.tts.local

/** Implemented in src/sherpa when the AAR is present; see SherpaEngineProvider. */
interface LocalTtsEngine {
    class Audio(val samples: FloatArray, val sampleRate: Int)

    fun generate(text: String, language: String, speed: Float, speakerId: Int): Audio
    fun release()
}
