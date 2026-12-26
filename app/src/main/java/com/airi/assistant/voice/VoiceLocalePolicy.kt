package com.airi.assistant.voice

import java.util.Locale

/**
 * Selects system TTS voices that can serve the active application language.
 *
 * This policy deliberately has no dependency on Android's [android.speech.tts.Voice]
 * so its language and offline guarantees are covered by JVM tests.
 */
internal object VoiceLocalePolicy {

    /**
     * A voice belongs in the personalization list only when it does not require a
     * network connection and it speaks the same language as the active app locale.
     * Region differences are accepted because TTS engines often ship regional voices
     * without a generic language voice.
     */
    fun isOnDeviceVoiceFor(
        appLocale: Locale,
        voiceLocale: Locale,
        requiresNetwork: Boolean
    ): Boolean = !requiresNetwork &&
        appLocale.language.isNotBlank() &&
        appLocale.language.equals(voiceLocale.language, ignoreCase = true)

    /**
     * Picks the synthesis language from the script of [text], so an Arabic reply
     * is not handed to an English voice (and the reverse).
     */
    fun speechLocaleFor(text: String, appLocale: Locale): Locale {
        var arabic = 0
        var latin = 0
        for (c in text) {
            if (!c.isLetter()) continue
            when (Character.UnicodeScript.of(c.code)) {
                Character.UnicodeScript.ARABIC -> arabic++
                Character.UnicodeScript.LATIN -> latin++
                else -> Unit
            }
        }
        if (arabic == 0 && latin == 0) return appLocale
        // Arabic replies often carry long English technical terms.
        return if (arabic * 2 >= latin) {
            if (appLocale.language == "ar") appLocale else Locale("ar")
        } else {
            if (appLocale.language == "ar") Locale.ENGLISH else appLocale
        }
    }
}
