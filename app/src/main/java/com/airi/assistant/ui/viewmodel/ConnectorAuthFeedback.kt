package com.airi.assistant.ui.viewmodel

import androidx.annotation.StringRes
import com.airi.assistant.R
import com.airi.assistant.connector.ConnectorAuthFailureReason

/**
 * Maps a typed authorization failure to its own localized message. Each
 * [ConnectorAuthFailureReason] has a distinct string; no reason falls back to
 * the Google sign-in message.
 */
internal object ConnectorAuthFeedback {
    @StringRes
    fun forReason(reason: ConnectorAuthFailureReason): Int = when (reason) {
        ConnectorAuthFailureReason.UNAVAILABLE -> R.string.connector_auth_err_unavailable
        ConnectorAuthFailureReason.CANCELLED -> R.string.connector_auth_err_cancelled
        ConnectorAuthFailureReason.SCOPE_REJECTED -> R.string.connector_auth_err_scope_rejected
        ConnectorAuthFailureReason.PROVIDER_UNAVAILABLE -> R.string.connector_auth_err_provider_unavailable
        ConnectorAuthFailureReason.PROVIDER_ERROR -> R.string.connector_auth_err_provider_error
        ConnectorAuthFailureReason.SESSION_EXPIRED -> R.string.connector_auth_err_session_expired
        ConnectorAuthFailureReason.INCOMPLETE_CALLBACK -> R.string.connector_auth_err_incomplete
        ConnectorAuthFailureReason.EXCHANGE_FAILED -> R.string.connector_auth_err_exchange_failed
        ConnectorAuthFailureReason.PERMISSIONS_CHANGED -> R.string.connector_auth_err_permissions_changed
        ConnectorAuthFailureReason.STORAGE_UNAVAILABLE -> R.string.connector_auth_err_storage
        ConnectorAuthFailureReason.HEALTH_CHECK_FAILED -> R.string.connector_auth_err_health_check
        ConnectorAuthFailureReason.TIMEOUT -> R.string.connector_auth_err_timeout
        ConnectorAuthFailureReason.ACCESS_PROFILE_REQUIRED -> R.string.connector_auth_err_access_profile
        ConnectorAuthFailureReason.NETWORK -> R.string.connector_auth_err_network
        ConnectorAuthFailureReason.RATE_LIMITED -> R.string.connector_auth_err_rate_limited
        ConnectorAuthFailureReason.UNKNOWN -> R.string.connector_auth_err_unknown
    }

    @StringRes
    fun forCode(code: String?): Int = forReason(ConnectorAuthFailureReason.fromCode(code))

    @StringRes
    fun connected(): Int = R.string.connector_auth_connected
}
