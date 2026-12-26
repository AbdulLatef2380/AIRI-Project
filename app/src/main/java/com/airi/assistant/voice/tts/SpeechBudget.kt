package com.airi.assistant.voice.tts

import com.airi.assistant.voice.VoiceExperiencePolicy

/**
 * Enforces the response-style limits across a whole streamed turn. Applying
 * them to each chunk separately would never shorten a long answer.
 */
class SpeechBudget {
    private var characters = 0
    private var sentences = 0
    private var exhausted = false

    fun reset() {
        characters = 0
        sentences = 0
        exhausted = false
    }

    /** [raw] is the unprocessed chunk and [speakable] is what would be spoken. */
    fun admit(raw: String, speakable: String, style: VoiceExperiencePolicy.ResponseStyle): Boolean {
        if (exhausted || speakable.isBlank()) return false
        if (sentences >= style.maxSentences ||
            (characters > 0 && characters + speakable.length > style.maxSpeechCharacters)
        ) {
            exhausted = true
            return false
        }
        characters += speakable.length
        val last = raw.trimEnd(' ', '\t', '\r').lastOrNull()
        if (last != null && last in SENTENCE_END) sentences++
        return true
    }

    private companion object {
        const val SENTENCE_END = ".!?؟。\n"
    }
}
