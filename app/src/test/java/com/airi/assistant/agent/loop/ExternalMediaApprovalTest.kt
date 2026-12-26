package com.airi.assistant.agent.loop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalMediaApprovalTest {
    @Test
    fun onlyPromptMediaNeedsApproval() {
        assertTrue(ExternalMediaApproval.applies("generate_image_from_prompt"))
        assertTrue(ExternalMediaApproval.applies("generate_video_from_prompt"))
        assertTrue(ExternalMediaApproval.applies("generate_music_from_prompt"))
        assertFalse(ExternalMediaApproval.applies("generate_pdf"))
        assertFalse(ExternalMediaApproval.applies("process_image"))
    }

    @Test
    fun videoMessageNamesProviderPromptLengthAndCost() {
        val text = ExternalMediaApproval.describe(
            "generate_video_from_prompt",
            mapOf("prompt" to "a calm sea", "duration_seconds" to "8"),
            "Google Gemini",
            arabic = false,
        )
        listOf("Google Gemini", "a calm sea", "8 s", "16:9", "charges").forEach {
            assertTrue(it, (text.action + text.details).contains(it))
        }
    }
}
