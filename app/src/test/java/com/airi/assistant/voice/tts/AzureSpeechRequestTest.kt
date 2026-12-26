package com.airi.assistant.voice.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AzureSpeechRequestTest {
    @Test
    fun regionCannotRedirectTheKeyToAnotherHost() {
        assertTrue(AzureSpeechRequest.isValidRegion("eastus"))
        assertFalse(AzureSpeechRequest.isValidRegion("evil.com/x"))
        assertFalse(AzureSpeechRequest.isValidRegion("a@evil"))
        assertFalse(AzureSpeechRequest.isValidRegion(""))
    }

    @Test
    fun textCannotInjectSsml() {
        val ssml = AzureSpeechRequest.ssml("</voice> & 'x'", "ar-EG-SalmaNeural", 1f, 1f)
        assertTrue("&lt;/voice&gt; &amp; &apos;x&apos;" in ssml)
        assertTrue("xml:lang='ar-EG'" in ssml)
        assertTrue("rate='+0%'" in ssml)
    }

    @Test
    fun unsupportedLanguagesStayOnDevice() {
        assertNull(AzureSpeechRequest.voiceFor("fr", "ar-EG-SalmaNeural"))
        assertEquals(AzureSpeechRequest.DEFAULT_ARABIC_VOICE, AzureSpeechRequest.voiceFor("ar", "unknown"))
    }
}
