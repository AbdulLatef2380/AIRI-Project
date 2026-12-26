package com.airi.assistant.voice.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.airi.assistant.voice.VoiceLocalePolicy
import com.airi.assistant.voice.VoicePreferencesStore
import java.util.Locale

/** Platform [TextToSpeech] implementation; applies saved voice settings to every utterance. */
class AndroidTtsSynthesizer(
    private val context: Context,
    private val callbacks: SpeechSynthesizer.Callbacks
) : SpeechSynthesizer {

    private var tts: TextToSpeech? = null

    @Volatile override var isReady: Boolean = false
        private set

    override val isSpeaking: Boolean get() = tts?.isSpeaking == true

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            val engine = tts
            if (status != TextToSpeech.SUCCESS || engine == null) {
                Log.w(TAG, "TextToSpeech init failed status=$status")
                return@TextToSpeech
            }
            if (engine.setLanguage(Locale.getDefault()) < TextToSpeech.LANG_AVAILABLE) {
                engine.setLanguage(Locale.ENGLISH)
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    callbacks.onUtteranceStart(utteranceId.orEmpty())
                }

                override fun onDone(utteranceId: String?) {
                    callbacks.onUtteranceDone(utteranceId.orEmpty())
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    callbacks.onUtteranceError(utteranceId.orEmpty())
                }
            })
            isReady = true
        }
    }

    override fun speak(text: String, utteranceId: String, flush: Boolean): Boolean {
        val engine = tts?.takeIf { isReady } ?: return false
        configureFor(engine, text)
        val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        return engine.speak(text, mode, null, utteranceId) == TextToSpeech.SUCCESS
    }

    private fun configureFor(engine: TextToSpeech, text: String) {
        // Digits, punctuation and the silent sentinel keep the previous voice.
        if (text.none { it.isLetter() }) return
        val prefs = VoicePreferencesStore.current(context)
        val target = VoiceLocalePolicy.speechLocaleFor(text, Locale.getDefault())
        // setLanguage resets to that language's default voice, so the saved
        // voice is re-applied afterwards only when it speaks the same language.
        if (engine.setLanguage(target) < TextToSpeech.LANG_AVAILABLE) {
            engine.setLanguage(Locale.getDefault())
        }
        VoicePreferencesStore.applyTo(engine, prefs.pitch, prefs.rate, prefs.voiceName, target)
    }

    override fun stop() {
        tts?.stop()
    }

    override fun shutdown() {
        isReady = false
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    private companion object {
        const val TAG = "AIRI_VOICE"
    }
}
