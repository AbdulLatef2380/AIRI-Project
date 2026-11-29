package com.airi.assistant.domain.event

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OAuthCallbackOutcomeTest {
    @Test
    fun successCarriesNoCode() {
        assertTrue(OAuthCallbackOutcome.Success.success)
        assertNull(OAuthCallbackOutcome.Success.code)
        assertEquals(OAuthCallbackOutcome.Success, OAuthCallbackOutcome.of(true, "anything"))
    }

    @Test
    fun knownFailureCodesSurviveCaseInsensitively() {
        assertEquals("oauth_state_invalid", OAuthCallbackOutcome.failure("OAUTH_STATE_INVALID").code)
        assertEquals("authorization_cancelled", OAuthCallbackOutcome.failure(" authorization_cancelled ").code)
        // GitHub typed failures arrive as lower-cased enum names.
        assertEquals("access_denied", OAuthCallbackOutcome.failure("ACCESS_DENIED").code)
        assertEquals("network_error", OAuthCallbackOutcome.failure("NETWORK_ERROR").code)
    }

    @Test
    fun unknownOrAttackerControlledCodesAreNeverEchoed() {
        val hostile = "<script>alert(1)</script>?code=SECRETCODE&state=SECRETSTATE"
        val outcome = OAuthCallbackOutcome.failure(hostile)
        assertEquals(OAuthCallbackCodes.UNKNOWN, outcome.code)
        assertFalse(outcome.toString().contains("SECRET"))
        assertEquals(OAuthCallbackCodes.UNKNOWN, OAuthCallbackOutcome.failure(null).code)
        assertEquals(OAuthCallbackCodes.UNKNOWN, OAuthCallbackOutcome.failure("").code)
    }

    @Test
    fun providerErrorParameterMapsToClosedVocabulary() {
        assertEquals(OAuthCallbackCodes.CANCELLED, OAuthCallbackCodes.fromProviderError("access_denied"))
        assertEquals(OAuthCallbackCodes.CANCELLED, OAuthCallbackCodes.fromProviderError("ACCESS_DENIED"))
        assertEquals(OAuthCallbackCodes.SCOPE_REJECTED, OAuthCallbackCodes.fromProviderError("invalid_scope"))
        assertEquals(OAuthCallbackCodes.PROVIDER_UNAVAILABLE, OAuthCallbackCodes.fromProviderError("temporarily_unavailable"))
        assertEquals(OAuthCallbackCodes.PROVIDER_UNAVAILABLE, OAuthCallbackCodes.fromProviderError("server_error"))
        assertEquals(OAuthCallbackCodes.PROVIDER_ERROR, OAuthCallbackCodes.fromProviderError("something_new"))
        assertEquals(OAuthCallbackCodes.PROVIDER_ERROR, OAuthCallbackCodes.fromProviderError(""))
        assertEquals(OAuthCallbackCodes.PROVIDER_ERROR, OAuthCallbackCodes.fromProviderError(null))
    }

    @Test
    fun everyMappedProviderErrorIsInsideTheClosedVocabulary() {
        listOf("access_denied", "invalid_scope", "server_error", "x", null).forEach {
            val mapped = OAuthCallbackCodes.fromProviderError(it)
            assertEquals(mapped, OAuthCallbackCodes.sanitize(mapped))
        }
    }

    @Test
    fun defaultEventOutcomeIsNotReportedAsSuccess() {
        val event = AppEvent.OAuthCallbackCompleted(provider = "github")
        assertFalse(event.outcome.success)
        val ok = AppEvent.OAuthCallbackCompleted("dropbox", OAuthCallbackOutcome.Success)
        assertTrue(ok.outcome.success)
        assertEquals("dropbox", ok.provider)
    }
}
