package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.CapabilityProfile
import com.airi.assistant.execution.ExecutionRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudRequestBudgetTest {
    private val genericCloud = CapabilityProfile.CLOUD_STREAMING

    @Test
    fun geminiFlashAcceptsImageAndVideoWithoutCountingBase64TransportBytesAsTokens() {
        val request = ExecutionRequest(
            prompt = "Summarize this image and video",
            requestedProviderId = "gemini",
            requestedModelId = "gemini-3.5-flash-lite",
            estimatedPromptTokens = 900_000,
            maxTokens = 4_096,
            imageParts = listOf(ExecutionRequest.ImagePart("image/jpeg", "A".repeat(2_000_000))),
            inlineDataParts = listOf(
                ExecutionRequest.InlineDataPart("video/mp4", "B".repeat(18_000_000), "clip.mp4")
            ),
        )

        assertTrue(CloudRequestBudget.canFit(request, genericCloud))
    }

    @Test
    fun geminiRejectsTextBudgetThatExceedsItsActualInputWindow() {
        val request = ExecutionRequest(
            prompt = "large",
            requestedProviderId = "GEMINI",
            requestedModelId = "gemini-3.5-flash-lite",
            estimatedPromptTokens = CloudRequestBudget.GEMINI_INPUT_CONTEXT_TOKENS,
            maxTokens = 1,
        )

        assertFalse(CloudRequestBudget.canFit(request, genericCloud))
    }

    @Test
    fun geminiChecksDocumentedInputAndOutputLimitsIndependently() {
        val request = ExecutionRequest(
            prompt = "near input limit",
            requestedProviderId = "gemini",
            requestedModelId = "gemini-3.5-flash-lite",
            estimatedPromptTokens = CloudRequestBudget.GEMINI_INPUT_CONTEXT_TOKENS - 128,
            maxTokens = CloudRequestBudget.GEMINI_MAX_OUTPUT_TOKENS,
        )

        assertTrue(CloudRequestBudget.canFit(request, genericCloud))
    }

    @Test
    fun openRouterGeminiModelUsesGeminiWindowButOtherCloudModelsKeepGenericLimit() {
        val openRouterGemini = ExecutionRequest(
            prompt = "large",
            requestedProviderId = "openrouter",
            requestedModelId = "google/gemini-2.5-flash",
            estimatedPromptTokens = 900_000,
            maxTokens = 1,
        )
        val otherProvider = openRouterGemini.copy(
            requestedProviderId = "openai",
            requestedModelId = "gpt-4o",
        )

        assertTrue(CloudRequestBudget.canFit(openRouterGemini, genericCloud))
        assertFalse(CloudRequestBudget.canFit(otherProvider, genericCloud))
    }

    @Test
    fun legacyGeminiModelKeepsGenericCloudLimit() {
        val request = ExecutionRequest(
            prompt = "large",
            requestedProviderId = "gemini",
            requestedModelId = "gemini-1.0-pro",
            estimatedPromptTokens = 200_000,
            maxTokens = 1,
        )

        assertFalse(CloudRequestBudget.canFit(request, genericCloud))
    }

    @Test
    fun geminiOutputReserveMatchesAdapterFloorAndRespectsDocumentedMaximum() {
        assertEquals(CloudRequestBudget.GEMINI_MIN_OUTPUT_TOKENS, CloudRequestBudget.geminiOutputBudget(512))
        assertEquals(10_000, CloudRequestBudget.geminiOutputBudget(10_000))
        assertEquals(CloudRequestBudget.GEMINI_MAX_OUTPUT_TOKENS, CloudRequestBudget.geminiOutputBudget(Int.MAX_VALUE))
    }
}
