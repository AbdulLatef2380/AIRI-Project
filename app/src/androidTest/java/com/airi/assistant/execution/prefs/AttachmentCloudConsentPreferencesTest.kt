package com.airi.assistant.execution.prefs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.airi.assistant.execution.CloudProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AttachmentCloudConsentPreferencesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var preferences: AttachmentCloudConsentPreferences

    @Before
    fun setUp() {
        preferences = AttachmentCloudConsentPreferences(context)
        preferences.clearAll()
    }

    @After
    fun tearDown() {
        preferences.clearAll()
    }

    @Test
    fun noSavedConsentRequiresPrompt() {
        assertFalse(preferences.isAllowed(CloudProvider.OPENAI))
    }

    @Test
    fun savedConsentAppliesOnlyToTheSameProvider() {
        preferences.setAllowed(CloudProvider.OPENAI, true)

        assertTrue(preferences.isAllowed(CloudProvider.OPENAI))
        assertFalse(preferences.isAllowed(CloudProvider.ANTHROPIC))
    }

    @Test
    fun clearingProviderConsentMakesPromptRequiredAgain() {
        preferences.setAllowed(CloudProvider.GEMINI, true)
        preferences.clear(CloudProvider.GEMINI)

        assertFalse(preferences.isAllowed(CloudProvider.GEMINI))
    }
}
