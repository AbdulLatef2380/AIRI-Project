package com.airi.assistant.connector

import com.airi.assistant.domain.event.OAuthCallbackCodes
import com.airi.assistant.support.ProjectFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectorAuthFailureReasonTest {
    private val locales = listOf("values", "values-ar", "values-es", "values-zh")

    private fun strings(dir: String): Map<String, String> {
        val text = ProjectFiles.text("src/main/res/$dir/strings.xml")
        return Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(text).associate { it.groupValues[1] to it.groupValues[2].trim() }
    }

    @Test
    fun everyKnownCodeResolvesToASpecificReason() {
        ConnectorAuthFailureReason.knownCodes.forEach { code ->
            assertNotEquals("code $code fell through to UNKNOWN", ConnectorAuthFailureReason.UNKNOWN, ConnectorAuthFailureReason.fromCode(code))
        }
    }

    @Test
    fun everyCodeProducedByTheManagerAndCallbackHasAReason() {
        val emitted = listOf(
            "integration_unavailable", "not_found", "configuration_required", "adapter_not_installed",
            "secure_storage_unavailable", "github_broker_required", "health_check_failed", "health_check_timeout",
            "credential_missing", "credential_rejected", "oauth_state_missing", "oauth_state_invalid",
            "oauth_scope_set_changed", "oauth_code_missing", "oauth_provider_unsupported", "token_exchange_failed",
            "not_registered", "oauth_configuration_invalid", "oauth_missing_client_id", "oauth_invalid_redirect_uri",
            "oauth_disabled_for_build", "oauth_broker_required", "oauth_broker_exchange_failed", "oauth_not_configured",
            "access_profile_required", "authorization_cancelled", "authorization_unavailable",
            OAuthCallbackCodes.CANCELLED, OAuthCallbackCodes.PROVIDER_ERROR, OAuthCallbackCodes.SCOPE_REJECTED,
            OAuthCallbackCodes.PROVIDER_UNAVAILABLE, OAuthCallbackCodes.STATE_INVALID, OAuthCallbackCodes.STATE_MISSING,
            OAuthCallbackCodes.CODE_MISSING,
            // lower-cased GithubAuthorizationFailureCode names
            "broker_not_configured", "invalid_project", "invalid_callback", "invalid_state", "project_mismatch",
            "network_error", "access_denied", "insufficient_permissions", "session_expired", "session_revoked",
            "secure_storage_unavailable", "corrupt_session", "http_unauthorized", "http_forbidden", "http_not_found",
            "http_conflict", "http_invalid_request", "rate_limited", "provider_unavailable", "http_failure",
        )
        emitted.forEach { code ->
            assertNotEquals("no specific reason for $code", ConnectorAuthFailureReason.UNKNOWN, ConnectorAuthFailureReason.fromCode(code))
        }
    }

    @Test
    fun unknownCodesAreUnknownNotMisclassified() {
        assertEquals(ConnectorAuthFailureReason.UNKNOWN, ConnectorAuthFailureReason.fromCode("zzz"))
        assertEquals(ConnectorAuthFailureReason.UNKNOWN, ConnectorAuthFailureReason.fromCode(null))
        assertEquals(ConnectorAuthFailureReason.UNKNOWN, ConnectorAuthFailureReason.fromCode(""))
    }

    @Test
    fun cancellationIsNotReportedAsNetworkOrConfigurationFailure() {
        assertEquals(ConnectorAuthFailureReason.CANCELLED, ConnectorAuthFailureReason.fromCode("authorization_cancelled"))
        assertEquals(ConnectorAuthFailureReason.CANCELLED, ConnectorAuthFailureReason.fromCode("access_denied"))
        assertEquals(ConnectorAuthFailureReason.SESSION_EXPIRED, ConnectorAuthFailureReason.fromCode("oauth_state_invalid"))
        assertTrue(ConnectorAuthFailureReason.fromCode("oauth_missing_client_id").isDeveloperConfiguration)
        assertTrue(!ConnectorAuthFailureReason.fromCode("network_error").isDeveloperConfiguration)
    }

    @Test
    fun everyReasonHasItsOwnDistinctMessageInEveryLocale() {
        val keys = ConnectorAuthFailureReason.values().map { it.messageKey }
        assertEquals("message keys must be unique", keys.size, keys.toSet().size)
        locales.forEach { dir ->
            val table = strings(dir)
            val messages = keys.map { key ->
                table[key] ?: error("$dir/strings.xml is missing $key")
            }
            assertEquals("$dir has duplicate failure messages", messages.size, messages.toSet().size)
            messages.forEach { assertTrue("$dir has a blank message", it.isNotBlank()) }
        }
    }

    @Test
    fun genericGoogleSignInTextIsNotAFailureReasonMessage() {
        val english = strings("values")
        val google = english.getValue("integration_google_sign_in_failed")
        ConnectorAuthFailureReason.values().forEach {
            assertNotEquals(google, english.getValue(it.messageKey))
        }
    }

    @Test
    fun feedbackMapperCoversEveryReason() {
        val source = ProjectFiles.text("src/main/java/com/airi/assistant/ui/viewmodel/ConnectorAuthFeedback.kt")
        ConnectorAuthFailureReason.values().forEach { reason ->
            val key = reason.messageKey
            assertTrue("ConnectorAuthFeedback does not map ${reason.name} to R.string.$key", source.contains("ConnectorAuthFailureReason.${reason.name} -> R.string.$key"))
        }
    }
}
