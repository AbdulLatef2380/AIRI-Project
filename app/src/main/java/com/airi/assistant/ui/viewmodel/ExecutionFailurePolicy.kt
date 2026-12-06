package com.airi.assistant.ui.viewmodel

import com.airi.assistant.R
import com.airi.assistant.execution.ExecutionFailure
import java.util.Locale

enum class ExecutionFailureStage {
    PREPARATION, AGENT_LOOP, PROVIDER, RESPONSE, ATTACHMENT, LOCAL_INFERENCE, TOOL, PERSISTENCE
}

enum class ExecutionFailureKind {
    UNKNOWN,
    NETWORK_UNAVAILABLE,
    NETWORK_INTERRUPTED,
    TOOL_FAILED,
    ARTIFACT_FAILED,
    LOCAL_MODEL_ERROR,
    LOCAL_MODEL_CANCELLED,
    PROCESS_INTERRUPTED,
    PROVIDER_CREDENTIALS,
    PROVIDER_MODEL_UNAVAILABLE,
    PROVIDER_QUOTA_EXHAUSTED,
    PROVIDER_CREDIT_EXHAUSTED,
    PROVIDER_SPEND_LIMIT,
    PROVIDER_REJECTED,
    PROVIDER_CONTEXT_LIMIT,
    PROVIDER_CONTENT_FILTERED,
    PROVIDER_RATE_LIMIT,
    PROVIDER_TIMEOUT,
    PROVIDER_UNAVAILABLE,
    PROVIDER_OVERLOADED,
    INTERNAL_ERROR,
    AGENT_LOOP_FAILED,
    AGENT_TIMEOUT,
    RESPONSE_FAILED,
    EMPTY_RESPONSE,
    CANCELLED,
}

data class ExecutionFailureClassification(
    val kind: ExecutionFailureKind,
    val stage: ExecutionFailureStage,
    val retryable: Boolean = false,
    val retryAfterMs: Long? = null,
    val recoveryAction: ExecutionFailure.RecoveryAction = ExecutionFailure.RecoveryAction.NONE,
)

/** Typed failures are authoritative; prose classification is kept only for legacy entry points. */
object ExecutionFailurePolicy {
    fun requiresProviderPause(kind: ExecutionFailureKind): Boolean = kind in setOf(
        ExecutionFailureKind.PROVIDER_CREDENTIALS,
        ExecutionFailureKind.PROVIDER_MODEL_UNAVAILABLE,
        ExecutionFailureKind.PROVIDER_QUOTA_EXHAUSTED,
        ExecutionFailureKind.PROVIDER_CREDIT_EXHAUSTED,
        ExecutionFailureKind.PROVIDER_SPEND_LIMIT,
    )

    fun classify(failure: ExecutionFailure): ExecutionFailureClassification = ExecutionFailureClassification(
        kind = failure.type.toKind(),
        stage = failure.stage.toUiStage(),
        retryable = failure.retryable,
        retryAfterMs = failure.retryAfterMs,
        recoveryAction = failure.recoveryAction,
    )

    fun messageResId(kind: ExecutionFailureKind): Int = when (kind) {
        ExecutionFailureKind.UNKNOWN,
        ExecutionFailureKind.TOOL_FAILED,
        ExecutionFailureKind.ARTIFACT_FAILED,
        ExecutionFailureKind.PROCESS_INTERRUPTED,
        ExecutionFailureKind.AGENT_LOOP_FAILED -> R.string.err_agent_loop_failed
        ExecutionFailureKind.NETWORK_UNAVAILABLE,
        ExecutionFailureKind.NETWORK_INTERRUPTED,
        ExecutionFailureKind.PROVIDER_UNAVAILABLE,
        ExecutionFailureKind.PROVIDER_OVERLOADED -> R.string.err_cloud_unavailable
        ExecutionFailureKind.INTERNAL_ERROR -> R.string.err_agent_loop_failed
        ExecutionFailureKind.LOCAL_MODEL_ERROR,
        ExecutionFailureKind.RESPONSE_FAILED -> R.string.err_generation_failed
        ExecutionFailureKind.LOCAL_MODEL_CANCELLED,
        ExecutionFailureKind.CANCELLED -> R.string.exec_generation_cancelled
        ExecutionFailureKind.PROVIDER_CREDENTIALS -> R.string.err_cloud_credentials_invalid
        ExecutionFailureKind.PROVIDER_MODEL_UNAVAILABLE -> R.string.err_cloud_model_unavailable
        ExecutionFailureKind.PROVIDER_QUOTA_EXHAUSTED,
        ExecutionFailureKind.PROVIDER_CREDIT_EXHAUSTED,
        ExecutionFailureKind.PROVIDER_SPEND_LIMIT -> R.string.err_cloud_quota_exhausted
        ExecutionFailureKind.PROVIDER_REJECTED -> R.string.err_cloud_request_rejected
        ExecutionFailureKind.PROVIDER_CONTEXT_LIMIT -> R.string.err_cloud_context_limit
        ExecutionFailureKind.PROVIDER_CONTENT_FILTERED -> R.string.err_cloud_content_filtered
        ExecutionFailureKind.PROVIDER_RATE_LIMIT -> R.string.err_cloud_rate_limited
        ExecutionFailureKind.PROVIDER_TIMEOUT -> R.string.err_cloud_timeout
        ExecutionFailureKind.AGENT_TIMEOUT -> R.string.err_agent_loop_timeout
        ExecutionFailureKind.EMPTY_RESPONSE -> R.string.err_empty_response
    }

    /** Compatibility only. New production execution paths must pass ExecutionFailure instead. */
    @Deprecated("Use classify(ExecutionFailure); legacy prose is not authoritative")
    fun classify(rawMessage: String?, responseStarted: Boolean): ExecutionFailureClassification {
        val message = rawMessage.orEmpty().lowercase(Locale.ROOT)
        return when {
            listOf("no network connection", "network is unavailable", "network unavailable", "internet is unavailable")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.NETWORK_UNAVAILABLE, ExecutionFailureStage.PREPARATION)
            listOf("connection lost", "network interruption", "disconnected during", "mid-stream connection")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.NETWORK_INTERRUPTED, ExecutionFailureStage.PROVIDER)
            listOf("artifact generation failed", "tool failed", "tool execution failed", "image_generation_failed")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.TOOL_FAILED, ExecutionFailureStage.AGENT_LOOP)
            listOf("local model cancelled", "local generation cancelled", "native cancellation")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.LOCAL_MODEL_CANCELLED, ExecutionFailureStage.RESPONSE)
            listOf("worker interrupted", "process interrupted", "process death")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.PROCESS_INTERRUPTED, ExecutionFailureStage.AGENT_LOOP)
            listOf("local llama", "llama native", "local inference failed", "native error")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.LOCAL_MODEL_ERROR, if (responseStarted) ExecutionFailureStage.RESPONSE else ExecutionFailureStage.AGENT_LOOP)
            listOf("invalid api key", "unauthorized", "http 401", "status 401", "authentication or permission failed", "check credentials")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.PROVIDER_CREDENTIALS, ExecutionFailureStage.PROVIDER)
            listOf("model is not available", "model not found", "http 404", "status 404", "model or provider endpoint was not found")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.PROVIDER_MODEL_UNAVAILABLE, ExecutionFailureStage.PROVIDER)
            listOf("quota exhausted", "quota exceeded", "billing quota", "provider credits are exhausted", "provider spending limit reached")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.PROVIDER_QUOTA_EXHAUSTED, ExecutionFailureStage.PROVIDER)
            listOf("context window", "context length", "prompt exceeds", "prompt too long", "too many tokens")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.PROVIDER_CONTEXT_LIMIT, ExecutionFailureStage.PROVIDER)
            listOf("content policy", "safety", "filtered", "content_filter")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.PROVIDER_CONTENT_FILTERED, ExecutionFailureStage.PROVIDER)
            listOf("rate limit", "rate-limiting", "rate limiting", "too many requests", "http 429", "status 429")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.PROVIDER_RATE_LIMIT, ExecutionFailureStage.PROVIDER)
            listOf("timed out", "timeout", "deadline exceeded")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.PROVIDER_TIMEOUT, ExecutionFailureStage.PROVIDER)
            listOf("rejected this request", "rejected the request", "invalid_request", "http 400")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.PROVIDER_REJECTED, ExecutionFailureStage.PROVIDER)
            listOf("server error", "unexpected error", "http 5", "network", "connection")
                .any(message::contains) -> ExecutionFailureClassification(ExecutionFailureKind.PROVIDER_UNAVAILABLE, ExecutionFailureStage.PROVIDER)
            responseStarted -> ExecutionFailureClassification(ExecutionFailureKind.RESPONSE_FAILED, ExecutionFailureStage.RESPONSE)
            else -> ExecutionFailureClassification(ExecutionFailureKind.AGENT_LOOP_FAILED, ExecutionFailureStage.AGENT_LOOP)
        }
    }

    private fun ExecutionFailure.Type.toKind(): ExecutionFailureKind = when (this) {
        ExecutionFailure.Type.UNKNOWN -> ExecutionFailureKind.UNKNOWN
        ExecutionFailure.Type.NETWORK_UNAVAILABLE -> ExecutionFailureKind.NETWORK_UNAVAILABLE
        ExecutionFailure.Type.NETWORK_INTERRUPTED -> ExecutionFailureKind.NETWORK_INTERRUPTED
        ExecutionFailure.Type.PROVIDER_CREDENTIALS -> ExecutionFailureKind.PROVIDER_CREDENTIALS
        ExecutionFailure.Type.PROVIDER_MODEL_UNAVAILABLE -> ExecutionFailureKind.PROVIDER_MODEL_UNAVAILABLE
        ExecutionFailure.Type.PROVIDER_QUOTA_EXHAUSTED -> ExecutionFailureKind.PROVIDER_QUOTA_EXHAUSTED
        ExecutionFailure.Type.PROVIDER_CREDIT_EXHAUSTED -> ExecutionFailureKind.PROVIDER_CREDIT_EXHAUSTED
        ExecutionFailure.Type.PROVIDER_SPEND_LIMIT -> ExecutionFailureKind.PROVIDER_SPEND_LIMIT
        ExecutionFailure.Type.PROVIDER_REJECTED -> ExecutionFailureKind.PROVIDER_REJECTED
        ExecutionFailure.Type.PROVIDER_CONTEXT_LIMIT -> ExecutionFailureKind.PROVIDER_CONTEXT_LIMIT
        ExecutionFailure.Type.PROVIDER_CONTENT_FILTERED -> ExecutionFailureKind.PROVIDER_CONTENT_FILTERED
        ExecutionFailure.Type.PROVIDER_RATE_LIMIT -> ExecutionFailureKind.PROVIDER_RATE_LIMIT
        ExecutionFailure.Type.PROVIDER_TIMEOUT -> ExecutionFailureKind.PROVIDER_TIMEOUT
        ExecutionFailure.Type.PROVIDER_UNAVAILABLE -> ExecutionFailureKind.PROVIDER_UNAVAILABLE
        ExecutionFailure.Type.PROVIDER_OVERLOADED -> ExecutionFailureKind.PROVIDER_OVERLOADED
        ExecutionFailure.Type.INTERNAL_ERROR -> ExecutionFailureKind.INTERNAL_ERROR
        ExecutionFailure.Type.LOCAL_MODEL_ERROR -> ExecutionFailureKind.LOCAL_MODEL_ERROR
        ExecutionFailure.Type.LOCAL_MODEL_CANCELLED -> ExecutionFailureKind.LOCAL_MODEL_CANCELLED
        ExecutionFailure.Type.TOOL_FAILED -> ExecutionFailureKind.TOOL_FAILED
        ExecutionFailure.Type.ARTIFACT_FAILED -> ExecutionFailureKind.ARTIFACT_FAILED
        ExecutionFailure.Type.PROCESS_INTERRUPTED -> ExecutionFailureKind.PROCESS_INTERRUPTED
        ExecutionFailure.Type.AGENT_TIMEOUT -> ExecutionFailureKind.AGENT_TIMEOUT
        ExecutionFailure.Type.RESPONSE_FAILED -> ExecutionFailureKind.RESPONSE_FAILED
        ExecutionFailure.Type.EMPTY_RESPONSE -> ExecutionFailureKind.EMPTY_RESPONSE
        ExecutionFailure.Type.CANCELLED -> ExecutionFailureKind.CANCELLED
    }

    private fun ExecutionFailure.Stage.toUiStage(): ExecutionFailureStage = when (this) {
        ExecutionFailure.Stage.PREPARATION -> ExecutionFailureStage.PREPARATION
        ExecutionFailure.Stage.PROVIDER -> ExecutionFailureStage.PROVIDER
        ExecutionFailure.Stage.LOCAL_INFERENCE -> ExecutionFailureStage.LOCAL_INFERENCE
        ExecutionFailure.Stage.AGENT_LOOP -> ExecutionFailureStage.AGENT_LOOP
        ExecutionFailure.Stage.TOOL -> ExecutionFailureStage.TOOL
        ExecutionFailure.Stage.RESPONSE -> ExecutionFailureStage.RESPONSE
        ExecutionFailure.Stage.ATTACHMENT -> ExecutionFailureStage.ATTACHMENT
        ExecutionFailure.Stage.PERSISTENCE -> ExecutionFailureStage.PERSISTENCE
    }
}
