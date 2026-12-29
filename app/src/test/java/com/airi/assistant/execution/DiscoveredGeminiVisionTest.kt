package com.airi.assistant.execution

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveredGeminiVisionTest {
    private fun reads(id: String) = ModelCapabilityEngine.fromCloud(CloudProvider.GEMINI, id)
        .isReady(Capability.IMAGE_UNDERSTANDING)

    @Test fun discoveredChatModelsReadImages() {
        assertTrue(reads("gemini-4-carbon"))
        assertTrue(reads("gemini-flash-latest"))
    }

    @Test fun nonChatAndOtherFamiliesStayBlocked() {
        assertFalse(reads("gemini-embedding-001"))
        assertFalse(reads("gemini-2.5-flash-preview-tts"))
        assertFalse(reads("gemma-4-31b-it"))
    }
}
