package com.airi.assistant.connector

/**
 * User-facing classes of connector authorization failure.
 *
 * Every AIRI failure code resolves to exactly one reason, and the UI layer maps
 * each reason to its own message, so one failure is never reported as another
 * (for example "network problem" for a cancelled consent screen).
 *
 * Pure Kotlin: no Android or resource dependency, so it is JVM-testable.
 */
enum class ConnectorAuthFailureReason(
    /** Name of this reason's own string resource (present in every locale). */
    val messageKey: String,
) {
    /** AIRI-side gap (adapter, configuration, broker): shown as a status, never as a user task. */
    UNAVAILABLE("connector_auth_err_unavailable"),
    CANCELLED("connector_auth_err_cancelled"),
    SCOPE_REJECTED("connector_auth_err_scope_rejected"),
    PROVIDER_UNAVAILABLE("connector_auth_err_provider_unavailable"),
    PROVIDER_ERROR("connector_auth_err_provider_error"),
    SESSION_EXPIRED("connector_auth_err_session_expired"),
    INCOMPLETE_CALLBACK("connector_auth_err_incomplete"),
    EXCHANGE_FAILED("connector_auth_err_exchange_failed"),
    PERMISSIONS_CHANGED("connector_auth_err_permissions_changed"),
    STORAGE_UNAVAILABLE("connector_auth_err_storage"),
    HEALTH_CHECK_FAILED("connector_auth_err_health_check"),
    TIMEOUT("connector_auth_err_timeout"),
    ACCESS_PROFILE_REQUIRED("connector_auth_err_access_profile"),
    NETWORK("connector_auth_err_network"),
    RATE_LIMITED("connector_auth_err_rate_limited"),
    UNKNOWN("connector_auth_err_unknown");

    /** True when the cause is a missing AIRI configuration the user cannot fix. */
    val isDeveloperConfiguration: Boolean get() = this == UNAVAILABLE

    companion object {
        private val byCode: Map<String, ConnectorAuthFailureReason> = buildMap {
            fun add(reason: ConnectorAuthFailureReason, vararg codes: String) = codes.forEach { put(it, reason) }
            add(
                UNAVAILABLE,
                "integration_unavailable", "adapter_not_installed", "configuration_required",
                "not_found", "not_registered", "oauth_configuration_invalid", "oauth_missing_client_id",
                "oauth_invalid_redirect_uri", "oauth_disabled_for_build", "oauth_broker_required",
                "oauth_not_configured", "oauth_provider_unsupported", "github_broker_required",
                "broker_not_configured", "authorization_unavailable", "invalid_project",
                "server_project_required", "invalid_connection_key", "invalid_scope_request",
                "invalid_authorization_session", "device_key_unavailable", "not_implemented",
                "broker_response_malformed",
            )
            add(CANCELLED, "authorization_cancelled", "access_denied")
            add(SCOPE_REJECTED, "oauth_scope_rejected", "insufficient_permissions", "oauth_consent_required")
            add(PROVIDER_UNAVAILABLE, "oauth_provider_unavailable", "provider_unavailable")
            add(PROVIDER_ERROR, "oauth_provider_error", "http_failure", "http_invalid_request", "http_not_found", "http_conflict")
            add(
                SESSION_EXPIRED,
                "oauth_state_invalid", "oauth_state_missing", "invalid_state", "oauth_session_expired",
                "project_mismatch", "wrong_project", "wrong_user", "wrong_connection",
                "stale_membership", "membership_stale", "reauth_required", "session_expired", "session_revoked",
                "http_unauthorized", "http_forbidden",
            )
            add(INCOMPLETE_CALLBACK, "oauth_code_missing", "invalid_callback")
            add(EXCHANGE_FAILED, "token_exchange_failed", "oauth_broker_exchange_failed", "credential_rejected", "corrupt_session")
            add(PERMISSIONS_CHANGED, "oauth_scope_set_changed")
            add(STORAGE_UNAVAILABLE, "secure_storage_unavailable")
            add(HEALTH_CHECK_FAILED, "health_check_failed", "connection_not_healthy", "health_failed")
            add(TIMEOUT, "health_check_timeout", "connection_health_timeout")
            add(PERMISSIONS_CHANGED, "connection_forbidden", "membership_forbidden", "connection_revoked")
            add(ACCESS_PROFILE_REQUIRED, "access_profile_required", "credential_missing")
            add(NETWORK, "network_error")
            add(RATE_LIMITED, "rate_limited")
        }

        /** Codes with an explicit mapping; used by tests to prove none is silently generic. */
        val knownCodes: Set<String> get() = byCode.keys

        fun fromCode(code: String?): ConnectorAuthFailureReason =
            byCode[code?.trim()?.lowercase().orEmpty()] ?: UNKNOWN
    }
}
