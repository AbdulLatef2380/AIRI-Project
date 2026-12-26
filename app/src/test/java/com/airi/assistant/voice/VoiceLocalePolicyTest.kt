package com.airi.assistant.voice

import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLocalePolicyTest {

    @Test
    fun speechLanguageFollowsTheScriptOfTheText() {
        val english = Locale("en", "US")
        org.junit.Assert.assertEquals("ar", VoiceLocalePolicy.speechLocaleFor("افتح تطبيق Android الآن", english).language)
        org.junit.Assert.assertEquals("en", VoiceLocalePolicy.speechLocaleFor("Open settings", Locale("ar", "SD")).language)
        org.junit.Assert.assertEquals(english, VoiceLocalePolicy.speechLocaleFor("123", english))
    }

    @Test
    fun acceptsAnOnDeviceVoiceForTheSameLanguageAcrossRegions() {
        assertTrue(
            VoiceLocalePolicy.isOnDeviceVoiceFor(
                appLocale = Locale("ar", "SA"),
                voiceLocale = Locale("ar", "EG"),
                requiresNetwork = false
            )
        )
    }

    @Test
    fun rejectsNetworkVoiceEvenWhenItMatchesTheAppLanguage() {
        assertFalse(
            VoiceLocalePolicy.isOnDeviceVoiceFor(
                appLocale = Locale.US,
                voiceLocale = Locale.UK,
                requiresNetwork = true
            )
        )
    }

    @Test
    fun rejectsDifferentOrBlankLanguages() {
        assertFalse(
            VoiceLocalePolicy.isOnDeviceVoiceFor(
                appLocale = Locale("ar"),
                voiceLocale = Locale.ENGLISH,
                requiresNetwork = false
            )
        )
        assertFalse(
            VoiceLocalePolicy.isOnDeviceVoiceFor(
                appLocale = Locale.ROOT,
                voiceLocale = Locale.ENGLISH,
                requiresNetwork = false
            )
        )
    }
}
