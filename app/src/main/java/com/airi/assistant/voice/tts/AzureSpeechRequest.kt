package com.airi.assistant.voice.tts

import java.util.Locale
import kotlin.math.roundToInt

/** Pure request building for the Azure AI Speech REST API. */
object AzureSpeechRequest {
    const val OUTPUT_FORMAT = "audio-24khz-48kbitrate-mono-mp3"
    const val DEFAULT_ARABIC_VOICE = "ar-EG-SalmaNeural"
    const val ENGLISH_VOICE = "en-US-JennyNeural"

    val ARABIC_VOICES = listOf(
        DEFAULT_ARABIC_VOICE, "ar-EG-ShakirNeural", "ar-SA-ZariyahNeural", "ar-SA-HamedNeural"
    )

    // The region becomes part of the host name that receives the API key.
    private val regionPattern = Regex("^[a-z0-9]{2,32}$")

    fun isValidRegion(region: String): Boolean = regionPattern.matches(region)

    fun endpoint(region: String): String {
        require(isValidRegion(region)) { "invalid Azure region" }
        return "https://$region.tts.speech.microsoft.com/cognitiveservices/v1"
    }

    /** Returns null for languages without a configured cloud voice. */
    fun voiceFor(language: String, arabicVoice: String): String? = when (language) {
        "ar" -> arabicVoice.takeIf { it in ARABIC_VOICES } ?: DEFAULT_ARABIC_VOICE
        "en" -> ENGLISH_VOICE
        else -> null
    }

    fun ssml(text: String, voice: String, pitch: Float, rate: Float): String {
        val locale = voice.split('-').take(2).joinToString("-")
        val ratePercent = percent((rate - 1f) * 100f)
        val pitchPercent = percent((pitch - 1f) * 50f)
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='$locale'>" +
            "<voice name='$voice'><prosody rate='$ratePercent' pitch='$pitchPercent'>" +
            escape(text) + "</prosody></voice></speak>"
    }

    private fun percent(value: Float): String = String.format(Locale.ROOT, "%+d%%", value.roundToInt())

    private fun escape(text: String): String = buildString {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '\'' -> append("&apos;")
                '"' -> append("&quot;")
                // XML 1.0 forbids the other control characters.
                else -> if (c >= ' ' || c == '\n' || c == '\t') append(c)
            }
        }
    }
}
