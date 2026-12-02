package com.airi.assistant.connector.app

/** Shared status classification for provider adapters; response bodies stay private. */
internal object ConnectorHttpFailurePolicy {
    data class Classification(val code: String, val retryable: Boolean)

    fun classify(status: Int): Classification = when (status) {
        401 -> Classification("authorization_required", false)
        403 -> Classification("permission_denied", false)
        404 -> Classification("provider_error", false)
        408 -> Classification("timeout", true)
        429 -> Classification("rate_limited", true)
        in 500..599 -> Classification("provider_unavailable", true)
        else -> Classification("provider_error", false)
    }

    fun classifyTelegram(status: Int, description: String): Classification {
        val normalized = description.lowercase()
        return when {
            normalized.contains("too many requests") -> Classification("rate_limited", true)
            normalized.contains("unauthorized") || normalized.contains("invalid token") ->
                Classification("authorization_required", false)
            normalized.contains("forbidden") || normalized.contains("chat not found") ||
                normalized.contains("not enough rights") -> Classification("permission_denied", false)
            else -> classify(status)
        }
    }
}
