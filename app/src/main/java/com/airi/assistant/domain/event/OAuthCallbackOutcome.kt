package com.airi.assistant.domain.event

/**
 * Non-sensitive result of one OAuth redirect.
 *
 * SECURITY CONTRACT: [code] is always a member of the closed set of AIRI-owned
 * codes below (never a provider-supplied string, never `error_description`,
 * never `code`, `state`, a verifier, or a token), so the value may safely cross
 * the event bus, UI state and diagnostics.
 */
class OAuthCallbackOutcome private constructor(
    val success: Boolean,
    val code: String?,
) {
    override fun toString(): String = if (success) "OAuthCallbackOutcome(success)" else "OAuthCallbackOutcome(failure=$code)"
    override fun equals(other: Any?): Boolean =
        other is OAuthCallbackOutcome && other.success == success && other.code == code
    override fun hashCode(): Int = 31 * success.hashCode() + (code?.hashCode() ?: 0)

    companion object {
        val Success = OAuthCallbackOutcome(true, null)

        /** Used only where a completion signal predates outcome reporting. */
        val Unknown = OAuthCallbackOutcome(false, OAuthCallbackCodes.UNKNOWN)

        /** Builds a failure; any code outside the closed set collapses to [OAuthCallbackCodes.UNKNOWN]. */
        fun failure(code: String?): OAuthCallbackOutcome =
            OAuthCallbackOutcome(false, OAuthCallbackCodes.sanitize(code))

        fun of(success: Boolean, code: String?): OAuthCallbackOutcome =
            if (success) Success else failure(code)
    }
}

/** Closed vocabulary of callback failure codes. Provider text never enters it. */
object OAuthCallbackCodes {
    const val UNKNOWN = "oauth_unknown"
    const val STATE_MISSING = "oauth_state_missing"
    const val STATE_INVALID = "oauth_state_invalid"
    const val CODE_MISSING = "oauth_code_missing"
    const val CANCELLED = "authorization_cancelled"
    const val PROVIDER_ERROR = "oauth_provider_error"
    const val SCOPE_REJECTED = "oauth_scope_rejected"
    const val CONSENT_REQUIRED = "oauth_consent_required"
    const val PROVIDER_UNAVAILABLE = "oauth_provider_unavailable"

    private val fixed = setOf(
        UNKNOWN, STATE_MISSING, STATE_INVALID, CODE_MISSING, CANCELLED,
        PROVIDER_ERROR, SCOPE_REJECTED, CONSENT_REQUIRED, PROVIDER_UNAVAILABLE,
        "secure_storage_unavailable", "integration_unavailable", "oauth_scope_set_changed",
        "oauth_provider_unsupported", "token_exchange_failed", "oauth_broker_exchange_failed",
        "oauth_broker_required", "not_registered", "health_check_failed", "health_check_timeout",
        "access_profile_required", "invalid_state", "invalid_project", "project_mismatch",
        "invalid_callback", "broker_not_configured", "network_error", "access_denied",
        "insufficient_permissions", "oauth_session_expired",
        // Lower-cased GithubAuthorizationFailureCode names (GitHub keeps its own typed result).
        "session_expired", "session_revoked", "corrupt_session", "http_unauthorized",
        "http_forbidden", "http_not_found", "http_conflict", "http_invalid_request",
        "rate_limited", "provider_unavailable", "http_failure",
    )

    /** Only exact known codes survive; everything else is replaced, never echoed. */
    fun sanitize(code: String?): String {
        val normalized = code?.trim()?.lowercase().orEmpty()
        return if (normalized in fixed) normalized else UNKNOWN
    }

    /**
     * Maps the RFC 6749 `error` redirect parameter to an AIRI code. The raw
     * value and `error_description` are intentionally discarded: both are
     * attacker-influenced free text.
     */
    fun fromProviderError(error: String?): String = when (error?.trim()?.lowercase()) {
        "access_denied", "user_cancelled", "user_cancelled_authorize" -> CANCELLED
        "invalid_scope" -> SCOPE_REJECTED
        "server_error", "temporarily_unavailable" -> PROVIDER_UNAVAILABLE
        else -> PROVIDER_ERROR
    }
}
