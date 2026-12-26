package com.airi.assistant.voice.tts

/**
 * Seam between speech orchestration (VoiceManager) and the engine that renders
 * audio. Audio focus, barge-in and turn completion stay with the caller, so an
 * alternative engine only has to queue text and report utterance progress.
 */
interface SpeechSynthesizer {
    interface Callbacks {
        fun onUtteranceStart(utteranceId: String)
        fun onUtteranceDone(utteranceId: String)
        fun onUtteranceError(utteranceId: String)
    }

    val isReady: Boolean
    val isSpeaking: Boolean

    /** Returns false when the engine rejected the text; no callback follows then. */
    fun speak(text: String, utteranceId: String, flush: Boolean): Boolean
    fun stop()
    fun shutdown()
}
