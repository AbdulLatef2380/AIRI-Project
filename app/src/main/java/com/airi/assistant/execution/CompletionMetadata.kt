package com.airi.assistant.execution

/** Normalized provider termination reason kept separate from user-facing errors. */
enum class CompletionReason {
    STOP,
    LENGTH_LIMIT,
    CONTENT_FILTER,
    TOOL_CALLS,
    CANCELLED,
    ERROR,
    CONNECTION_LOST,
    UNKNOWN,
}

/**
 * Provider-neutral completion evidence.
 *
 * [rawReason] is retained for diagnostics and provider-specific behavior, but
 * must never contain credentials or response content. The normalized [reason]
 * is what AgentLoop and UI policy should consume.
 */
data class CompletionMetadata(
    val reason: CompletionReason = CompletionReason.UNKNOWN,
    val rawReason: String? = null,
    val providerId: String = "",
    val terminal: Boolean = true,
    /** Number of additional provider requests used to finish this response. */
    val continuationHops: Int = 0,
    /** Model/provider requested by the caller before routing or fallback. */
    val requestedModelId: String = "",
    val requestedProviderId: String = "",
    /** Model/provider that actually served the successful response. */
    val resolvedModelId: String = "",
    val resolvedProviderId: String = "",
    /** Redacted, bounded reason for changing the requested execution target. */
    val fallbackReason: String? = null,
    /** Provider-reported input token count for this single request, when available. */
    val promptTokens: Int? = null,
    /** Provider-reported output token count for this single request, when available. */
    val completionTokens: Int? = null,
    /** exact_provider, estimated_local, or unavailable. */
    val usageSource: String = USAGE_UNAVAILABLE,
) {
    companion object {
        const val USAGE_EXACT_PROVIDER = "exact_provider"
        const val USAGE_ESTIMATED_LOCAL = "estimated_local"
        const val USAGE_UNAVAILABLE = "unavailable"

        fun fromProvider(providerId: String, rawReason: String?): CompletionMetadata {
            val normalized = rawReason?.trim()?.uppercase().orEmpty()
            val reason = when (normalized) {
                "STOP", "END_TURN", "COMPLETED", "DONE", "MESSAGE_STOP", "LOCAL_NATIVE_COMPLETE" -> CompletionReason.STOP
                "LENGTH", "MAX_TOKENS", "MAX_OUTPUT_TOKENS", "TOKEN_LIMIT", "MODEL_LENGTH",
                "INCOMPLETE", "INCOMPLETE_DETAILS", "PAUSE_TURN", "CONTINUATION" -> CompletionReason.LENGTH_LIMIT
                "SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", "CONTENT_FILTER", "SPII", "IMAGE_SAFETY" -> CompletionReason.CONTENT_FILTER
                "TOOL_CALLS", "FUNCTION_CALL", "TOOL_USE" -> CompletionReason.TOOL_CALLS
                "CANCELLED", "CANCELED" -> CompletionReason.CANCELLED
                "ERROR", "FAILED" -> CompletionReason.ERROR
                "CONNECTION_LOST", "DISCONNECTED", "EOF", "NETWORK_ERROR" -> CompletionReason.CONNECTION_LOST
                else -> CompletionReason.UNKNOWN
            }
            return CompletionMetadata(reason, rawReason?.takeIf { it.isNotBlank() }, providerId)
        }
    }
}
