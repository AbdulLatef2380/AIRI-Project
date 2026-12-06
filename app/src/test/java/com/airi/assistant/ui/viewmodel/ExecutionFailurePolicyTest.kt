package com.airi.assistant.ui.viewmodel

import com.airi.assistant.execution.ExecutionFailure
import org.junit.Assert.assertEquals
import org.junit.Test

class ExecutionFailurePolicyTest {
    @Test
    fun providerRejectionIsReportedAtTheProviderStage() {
        val result = ExecutionFailurePolicy.classify(
            "The cloud provider rejected this request. Review the model settings and try again.",
            responseStarted = false
        )

        assertEquals(ExecutionFailureKind.PROVIDER_REJECTED, result.kind)
        assertEquals(ExecutionFailureStage.PROVIDER, result.stage)
    }

    @Test
    fun providerDiagnosticsKeepTheirSpecificCause() {
        val cases = listOf(
            "Invalid API key for Gemini. Check Settings → API Keys." to ExecutionFailureKind.PROVIDER_CREDENTIALS,
            "The selected model is not available at OpenRouter. Choose another model." to ExecutionFailureKind.PROVIDER_MODEL_UNAVAILABLE,
            "Gemini quota exhausted. Check your billing dashboard." to ExecutionFailureKind.PROVIDER_QUOTA_EXHAUSTED,
            "Prompt too long for Gemini. Try a shorter message." to ExecutionFailureKind.PROVIDER_CONTEXT_LIMIT,
            "Gemini is rate-limiting requests. Please wait a moment." to ExecutionFailureKind.PROVIDER_RATE_LIMIT,
            "Custom endpoint timed out. Check your internet connection." to ExecutionFailureKind.PROVIDER_TIMEOUT,
            "Connection to Ollama was lost mid-stream." to ExecutionFailureKind.PROVIDER_UNAVAILABLE
        )

        cases.forEach { (message, expectedKind) ->
            val result = ExecutionFailurePolicy.classify(message, responseStarted = false)
            assertEquals(message, expectedKind, result.kind)
            assertEquals(message, ExecutionFailureStage.PROVIDER, result.stage)
        }
    }

    @Test
    fun contextAndRateLimitFailuresKeepTheirSpecificCause() {
        assertEquals(
            ExecutionFailureKind.PROVIDER_CONTEXT_LIMIT,
            ExecutionFailurePolicy.classify("Prompt exceeds model context window", false).kind
        )
        assertEquals(
            ExecutionFailureKind.PROVIDER_RATE_LIMIT,
            ExecutionFailurePolicy.classify("Too many requests (HTTP 429)", false).kind
        )
    }

    @Test
    fun onlyPersistentProviderConfigurationFailuresPauseTheTask() {
        assertEquals(true, ExecutionFailurePolicy.requiresProviderPause(ExecutionFailureKind.PROVIDER_CREDENTIALS))
        assertEquals(true, ExecutionFailurePolicy.requiresProviderPause(ExecutionFailureKind.PROVIDER_MODEL_UNAVAILABLE))
        assertEquals(true, ExecutionFailurePolicy.requiresProviderPause(ExecutionFailureKind.PROVIDER_QUOTA_EXHAUSTED))
        assertEquals(false, ExecutionFailurePolicy.requiresProviderPause(ExecutionFailureKind.PROVIDER_REJECTED))
        assertEquals(false, ExecutionFailurePolicy.requiresProviderPause(ExecutionFailureKind.PROVIDER_RATE_LIMIT))
        assertEquals(false, ExecutionFailurePolicy.requiresProviderPause(ExecutionFailureKind.PROVIDER_TIMEOUT))
    }

    @Test
    fun normalizedCloudErrorMessagesMapToPauseableCategories() {
        val credential = ExecutionFailurePolicy.classify("Authentication or permission failed — check credentials", false)
        val model = ExecutionFailurePolicy.classify("Model or provider endpoint was not found", false)
        val quota = ExecutionFailurePolicy.classify("Provider spending limit reached", false)
        assertEquals(ExecutionFailureKind.PROVIDER_CREDENTIALS, credential.kind)
        assertEquals(ExecutionFailureKind.PROVIDER_MODEL_UNAVAILABLE, model.kind)
        assertEquals(ExecutionFailureKind.PROVIDER_QUOTA_EXHAUSTED, quota.kind)
        assertEquals(true, ExecutionFailurePolicy.requiresProviderPause(credential.kind))
        assertEquals(true, ExecutionFailurePolicy.requiresProviderPause(model.kind))
        assertEquals(true, ExecutionFailurePolicy.requiresProviderPause(quota.kind))
    }

    @Test
    fun genericFailureStageTracksWhetherTheModelStartedResponding() {
        val beforeResponse = ExecutionFailurePolicy.classify("unexpected local failure", false)
        val duringResponse = ExecutionFailurePolicy.classify("unexpected local failure", true)

        assertEquals(ExecutionFailureStage.AGENT_LOOP, beforeResponse.stage)
        assertEquals(ExecutionFailureStage.RESPONSE, duringResponse.stage)
    }

    @Test
    fun nonProviderTerminalCausesKeepActionableCategories() {
        val cases = listOf(
            "No network connection is available" to ExecutionFailureKind.NETWORK_UNAVAILABLE,
            "Connection lost mid-stream" to ExecutionFailureKind.NETWORK_INTERRUPTED,
            "Artifact generation failed; no automatic retry was performed." to ExecutionFailureKind.TOOL_FAILED,
            "Local inference failed: native error" to ExecutionFailureKind.LOCAL_MODEL_ERROR,
            "Local model cancelled" to ExecutionFailureKind.LOCAL_MODEL_CANCELLED,
            "Worker interrupted after process death" to ExecutionFailureKind.PROCESS_INTERRUPTED,
        )

        cases.forEach { (message, expected) ->
            assertEquals(message, expected, ExecutionFailurePolicy.classify(message, responseStarted = false).kind)
        }
    }

    @Test
    fun typedFailureClassificationIgnoresProviderProseAndPreservesRecoveryMetadata() {
        val first = ExecutionFailure(
            type = ExecutionFailure.Type.PROVIDER_RATE_LIMIT,
            stage = ExecutionFailure.Stage.PROVIDER,
            code = "RATE_LIMITED",
            providerId = "openai",
            retryable = true,
            retryAfterMs = 12_000,
            recoveryAction = ExecutionFailure.RecoveryAction.RETRY_AFTER_DELAY,
            safeMessage = "Rate limited",
        )
        val second = first.copy(safeMessage = "Authentication failed and request rejected")

        val mappedFirst = ExecutionFailurePolicy.classify(first)
        val mappedSecond = ExecutionFailurePolicy.classify(second)
        assertEquals(ExecutionFailureKind.PROVIDER_RATE_LIMIT, mappedFirst.kind)
        assertEquals(mappedFirst.kind, mappedSecond.kind)
        assertEquals(ExecutionFailureStage.PROVIDER, mappedFirst.stage)
        assertEquals(true, mappedFirst.retryable)
        assertEquals(12_000L, mappedFirst.retryAfterMs)
        assertEquals(ExecutionFailure.RecoveryAction.RETRY_AFTER_DELAY, mappedFirst.recoveryAction)
    }

    @Test
    fun everyTypedFailureHasAStableUiCategoryAndNeverFallsBackToAgentLoopFailed() {
        ExecutionFailure.Type.entries.forEach { type ->
            val failure = ExecutionFailure(
                type = type,
                stage = if (type.name.startsWith("PROVIDER_")) ExecutionFailure.Stage.PROVIDER else ExecutionFailure.Stage.AGENT_LOOP,
                code = "contract_${type.name.lowercase()}",
            )

            val classification = ExecutionFailurePolicy.classify(failure)
            org.junit.Assert.assertNotEquals(
                "Typed $type must not be rendered as the legacy generic loop failure",
                ExecutionFailureKind.AGENT_LOOP_FAILED,
                classification.kind,
            )
            assertEquals(
                "Every typed failure must have a real localized message",
                true,
                ExecutionFailurePolicy.messageResId(classification.kind) != 0,
            )
        }
    }
}
