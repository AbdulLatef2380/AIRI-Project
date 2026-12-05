package com.airi.assistant.ui.viewmodel

import java.util.Locale

enum class ExecutionFailureStage {
    PREPARATION,
    AGENT_LOOP,
    PROVIDER,
    RESPONSE,
    ATTACHMENT
}

enum class ExecutionFailureKind {
    NETWORK_UNAVAILABLE,
    NETWORK_INTERRUPTED,
    TOOL_FAILED,
    LOCAL_MODEL_ERROR,
    LOCAL_MODEL_CANCELLED,
    PROCESS_INTERRUPTED,
    PROVIDER_CREDENTIALS,
    PROVIDER_MODEL_UNAVAILABLE,
    PROVIDER_QUOTA_EXHAUSTED,
    PROVIDER_REJECTED,
    PROVIDER_CONTEXT_LIMIT,
    PROVIDER_CONTENT_FILTERED,
    PROVIDER_RATE_LIMIT,
    PROVIDER_TIMEOUT,
    PROVIDER_UNAVAILABLE,
    AGENT_LOOP_FAILED,
    RESPONSE_FAILED
}

data class ExecutionFailureClassification(
    val kind: ExecutionFailureKind,
    val stage: ExecutionFailureStage
)

/** Maps backend diagnostics to a safe, localized UI category without exposing provider prose. */
object ExecutionFailurePolicy {
    /** Only provider configuration/entitlement failures pause a task; prompt and transient failures do not. */
    fun requiresProviderPause(kind: ExecutionFailureKind): Boolean = kind in setOf(
        ExecutionFailureKind.PROVIDER_CREDENTIALS,
        ExecutionFailureKind.PROVIDER_MODEL_UNAVAILABLE,
        ExecutionFailureKind.PROVIDER_QUOTA_EXHAUSTED,
    )

    fun classify(rawMessage: String?, responseStarted: Boolean): ExecutionFailureClassification {
        val message = rawMessage.orEmpty().lowercase(Locale.ROOT)
        return when {
            listOf("no network connection", "network is unavailable", "network unavailable", "internet is unavailable")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.NETWORK_UNAVAILABLE,
                ExecutionFailureStage.PREPARATION
            )
            listOf("connection lost", "network interruption", "disconnected during", "mid-stream connection")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.NETWORK_INTERRUPTED,
                ExecutionFailureStage.PROVIDER
            )
            listOf("artifact generation failed", "tool failed", "tool execution failed", "image_generation_failed")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.TOOL_FAILED,
                ExecutionFailureStage.AGENT_LOOP
            )
            listOf("local model cancelled", "local generation cancelled", "native cancellation")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.LOCAL_MODEL_CANCELLED,
                ExecutionFailureStage.RESPONSE
            )
            listOf("worker interrupted", "process interrupted", "process death")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.PROCESS_INTERRUPTED,
                ExecutionFailureStage.AGENT_LOOP
            )
            listOf("local llama", "llama native", "local inference failed", "native error")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.LOCAL_MODEL_ERROR,
                if (responseStarted) ExecutionFailureStage.RESPONSE else ExecutionFailureStage.AGENT_LOOP
            )
            listOf("invalid api key", "unauthorized", "http 401", "status 401", "authentication or permission failed", "check credentials")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.PROVIDER_CREDENTIALS,
                ExecutionFailureStage.PROVIDER
            )
            listOf("model is not available", "model not found", "http 404", "status 404", "model or provider endpoint was not found")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.PROVIDER_MODEL_UNAVAILABLE,
                ExecutionFailureStage.PROVIDER
            )
            listOf("quota exhausted", "quota exceeded", "billing quota", "provider credits are exhausted", "provider spending limit reached")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.PROVIDER_QUOTA_EXHAUSTED,
                ExecutionFailureStage.PROVIDER
            )
            listOf("context window", "context length", "prompt exceeds", "prompt too long", "too many tokens")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.PROVIDER_CONTEXT_LIMIT,
                ExecutionFailureStage.PROVIDER
            )
            listOf("content policy", "safety", "filtered", "content_filter")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.PROVIDER_CONTENT_FILTERED,
                ExecutionFailureStage.PROVIDER
            )
            listOf("rate limit", "rate-limiting", "rate limiting", "too many requests", "http 429", "status 429")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.PROVIDER_RATE_LIMIT,
                ExecutionFailureStage.PROVIDER
            )
            listOf("timed out", "timeout", "deadline exceeded")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.PROVIDER_TIMEOUT,
                ExecutionFailureStage.PROVIDER
            )
            listOf("rejected this request", "rejected the request", "invalid_request", "http 400")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.PROVIDER_REJECTED,
                ExecutionFailureStage.PROVIDER
            )
            listOf("server error", "unexpected error", "http 5", "network", "connection")
                .any(message::contains) -> ExecutionFailureClassification(
                ExecutionFailureKind.PROVIDER_UNAVAILABLE,
                ExecutionFailureStage.PROVIDER
            )
            responseStarted -> ExecutionFailureClassification(
                ExecutionFailureKind.RESPONSE_FAILED,
                ExecutionFailureStage.RESPONSE
            )
            else -> ExecutionFailureClassification(
                ExecutionFailureKind.AGENT_LOOP_FAILED,
                ExecutionFailureStage.AGENT_LOOP
            )
        }
    }
}
