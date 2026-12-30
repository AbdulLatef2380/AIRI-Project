package com.airi.assistant.execution.cloud

import com.airi.assistant.ai.OutputBudgetPolicy
import com.airi.assistant.execution.CapabilityProfile
import com.airi.assistant.execution.ExecutionRequest

/** Provider-aware admission checks for cloud requests. */
object CloudRequestBudget {
    const val GEMINI_INPUT_CONTEXT_TOKENS = 1_048_576
    const val GEMINI_MAX_OUTPUT_TOKENS = 65_536
    const val GEMINI_MIN_OUTPUT_TOKENS = 8_192
    const val GEMINI_LONG_FORM_OUTPUT_TOKENS = 32_768

    /**
     * Gemini prices media from its decoded content (for example, image tiles and
     * video frames over time), not from the Base64 transport string length. AIRI
     * currently has no reliable image dimensions/video duration in the request,
     * so Gemini's exact media count is left to the provider rather than rejecting
     * a valid request from a fabricated Base64-derived estimate. The documented
     * input-token limit and output-token limit are checked independently.
     * Other providers retain their existing conservative budget behavior.
     */
    fun canFit(request: ExecutionRequest, fallback: CapabilityProfile): Boolean {
        if (!usesGeminiContext(request)) return fallback.canFit(request)

        val normalizedOutput = geminiOutputBudget(request.maxTokens)
        val inputWithSafetyReserve = request.estimatedPromptTokens.coerceAtLeast(0).toLong() + SAFETY_RESERVE_TOKENS
        return inputWithSafetyReserve <= GEMINI_INPUT_CONTEXT_TOKENS.toLong() &&
            normalizedOutput <= GEMINI_MAX_OUTPUT_TOKENS
    }

    fun geminiOutputBudget(requestedTokens: Int): Int =
        // Hidden reasoning shares this cap, so a long-form request (a whole program) needs
        // headroom above its visible budget or it stops at MAX_TOKENS.
        (if (requestedTokens >= OutputBudgetPolicy.CODE_TASK_TOKENS) {
            requestedTokens.coerceAtLeast(GEMINI_LONG_FORM_OUTPUT_TOKENS)
        } else requestedTokens.coerceAtLeast(GEMINI_MIN_OUTPUT_TOKENS))
            .coerceAtMost(GEMINI_MAX_OUTPUT_TOKENS)

    private fun usesGeminiContext(request: ExecutionRequest): Boolean {
        val provider = request.requestedProviderId.trim()
        val model = request.requestedModelId.trim().lowercase()
        val geminiModel = when {
            provider.equals("gemini", ignoreCase = true) -> model.removePrefix("models/")
            provider.equals("openrouter", ignoreCase = true) && model.startsWith("google/") ->
                model.removePrefix("google/")
            else -> return false
        }
        // A blank Gemini model resolves to GeminiAdapter.DEFAULT_MODEL. Do not
        // apply this window to legacy Gemini 1.0 or arbitrary OpenRouter models.
        if (geminiModel.isBlank()) return provider.equals("gemini", ignoreCase = true)
        return geminiModel == "gemini-3.5-flash-lite" ||
            geminiModel.startsWith("gemini-1.5-") ||
            geminiModel.startsWith("gemini-1.6-") ||
            Regex("^gemini-[2-9](?:\\.\\d+)?-(?:flash|pro)(?:-|$)").containsMatchIn(geminiModel)
    }

    private const val SAFETY_RESERVE_TOKENS = 128L
}
