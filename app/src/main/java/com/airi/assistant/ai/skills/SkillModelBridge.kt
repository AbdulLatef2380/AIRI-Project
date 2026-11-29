package com.airi.assistant.ai.skills

import android.content.Context
import android.util.Log
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.HybridOrchestrator

/**
 * SkillModelBridge — gives skills access to the active LLM without exposing
 * the full [HybridOrchestrator] API surface.
 *
 * Skills that declare [SkillModelAccess.CHAT] or [SkillModelAccess.CHAT_WITH_ROUTING]
 * receive this bridge via [SkillContext.modelBridge] and can call
 * [complete] to get a single-turn text completion from the model.
 */
interface SkillModelBridge {
    /**
     * Run a single-turn completion.
     *
     * @param prompt       The user-facing content.
     * @param systemPrompt Optional system instruction override.
     * @param maxTokens    Soft token budget hint for the backend.
     * @return             The model's text response, or an error message.
     */
    suspend fun complete(
        prompt:       String,
        systemPrompt: String = "You are a helpful AI assistant. Complete the task accurately and concisely.",
        maxTokens:    Int    = 512
    ): String

    /**
     * Typed variant of [complete] (audit 1.7). Callers should branch on [ModelCompletion] instead of
     * sniffing "Error:" prefixes. The default adapts legacy implementations that still return the
     * prefixed strings produced by [complete]; the real bridge overrides it with a native result.
     */
    suspend fun completeResult(
        prompt:       String,
        systemPrompt: String = "You are a helpful AI assistant. Complete the task accurately and concisely.",
        maxTokens:    Int    = 512
    ): ModelCompletion {
        val text = complete(prompt, systemPrompt, maxTokens)
        return when {
            text.startsWith(LEGACY_CALL_ERROR_PREFIX) || text.startsWith(LEGACY_MODEL_ERROR_PREFIX) ->
                ModelCompletion.Failure(text)
            else -> ModelCompletion.Success(text)
        }
    }

    companion object {
        internal const val LEGACY_CALL_ERROR_PREFIX = "Error:"
        internal const val LEGACY_MODEL_ERROR_PREFIX = "Model error:"

        /**
         * Create a bridge backed by a live [HybridOrchestrator].
         * When orchestrator is null, returns a no-op bridge that clearly
         * informs the skill that no model is available.
         */
        fun create(orchestrator: HybridOrchestrator?, context: Context): SkillModelBridge =
            if (orchestrator != null) {
                HybridOrchestratorModelBridge(orchestrator, context)
            } else {
                NoOpModelBridge
            }
    }
}

// ─────────────────────────────────────────────────────────────────────────────

/** Closed result of a single-turn model call (audit 1.7). */
sealed interface ModelCompletion {
    data class Success(val text: String) : ModelCompletion
    /** The backend reported no text, e.g. the model returned an empty stream. */
    data object Empty : ModelCompletion
    data class Failure(val message: String) : ModelCompletion
}

private class HybridOrchestratorModelBridge(
    private val orchestrator: HybridOrchestrator,
    private val context:      Context
) : SkillModelBridge {

    override suspend fun complete(
        prompt:       String,
        systemPrompt: String,
        maxTokens:    Int
    ): String = when (val r = completeResult(prompt, systemPrompt, maxTokens)) {
        is ModelCompletion.Success -> r.text
        ModelCompletion.Empty      -> "No response from model."
        is ModelCompletion.Failure -> r.message
    }

    override suspend fun completeResult(
        prompt:       String,
        systemPrompt: String,
        maxTokens:    Int
    ): ModelCompletion {
        val sb = StringBuilder()
        var errorMsg: String? = null

        try {
            val request = ExecutionRequest(
                prompt       = prompt,
                systemPrompt = systemPrompt,
                maxTokens    = maxTokens
            )
            orchestrator.executeStream(
                request    = request,
                context    = context,
                onToken    = { token -> sb.append(token) },
                onComplete = { _, _, _, _ -> },
                onError    = { err, _ -> errorMsg = err }
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("SkillModelBridge", "Model completion failed: ${e.message}")
            return ModelCompletion.Failure("Error: Model call failed — ${e.message ?: "unknown error"}")
        }

        errorMsg?.let { return ModelCompletion.Failure("Model error: $it") }

        val response = sb.toString().trim()
        return if (response.isBlank()) ModelCompletion.Empty else ModelCompletion.Success(response)
    }
}

// ─────────────────────────────────────────────────────────────────────────────

private object NoOpModelBridge : SkillModelBridge {
    private const val MESSAGE =
        "Model not available. Load a local model or configure a cloud provider in Settings → AI Models."
    override suspend fun complete(prompt: String, systemPrompt: String, maxTokens: Int): String = MESSAGE
    override suspend fun completeResult(prompt: String, systemPrompt: String, maxTokens: Int): ModelCompletion =
        ModelCompletion.Failure(MESSAGE)
}
