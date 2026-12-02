package com.airi.assistant.connector.app

/** Pure input and HTTP policy for Gmail actions; kept JVM-testable. */
internal object GmailRequestPolicy {
    const val MAX_QUERY_LENGTH = 512
    const val MAX_MESSAGE_ID_LENGTH = 512

    fun maxResults(raw: String?): Result<Int> {
        if (raw == null) return Result.success(10)
        val value = raw.toIntOrNull() ?: return Result.failure(IllegalArgumentException("max_results must be an integer"))
        return if (value in 1..100) Result.success(value)
        else Result.failure(IllegalArgumentException("max_results must be between 1 and 100"))
    }

    fun query(raw: String?): Result<String> {
        val value = raw.orEmpty().trim()
        return if (value.length <= MAX_QUERY_LENGTH) Result.success(value)
        else Result.failure(IllegalArgumentException("query exceeds the Gmail limit"))
    }

    fun messageId(raw: String?): Result<String> {
        val value = raw.orEmpty().trim()
        return if (value.isNotBlank() && value.length <= MAX_MESSAGE_ID_LENGTH) Result.success(value)
        else Result.failure(IllegalArgumentException("message_id is required and must be at most 512 characters"))
    }

    fun failureCode(status: Int): String = when (status) {
        401 -> "authorization_required"
        403 -> "permission_denied"
        429 -> "rate_limited"
        in 500..599 -> "provider_unavailable"
        else -> "api_error"
    }

    fun retryable(status: Int): Boolean = status == 429 || status in 500..599
}
