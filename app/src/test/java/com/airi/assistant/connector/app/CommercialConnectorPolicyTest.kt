package com.airi.assistant.connector.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommercialConnectorPolicyTest {
    @Test
    fun gmailRejectsOutOfRangeAndOversizedInputs() {
        assertTrue(GmailRequestPolicy.maxResults(null).isSuccess)
        assertEquals(100, GmailRequestPolicy.maxResults("100").getOrThrow())
        assertTrue(GmailRequestPolicy.maxResults("0").isFailure)
        assertTrue(GmailRequestPolicy.maxResults("101").isFailure)
        assertTrue(GmailRequestPolicy.maxResults("not-a-number").isFailure)
        assertTrue(GmailRequestPolicy.query("x".repeat(513)).isFailure)
        assertTrue(GmailRequestPolicy.messageId(" ").isFailure)
    }

    @Test
    fun gmailClassifiesUnauthorizedAndForbiddenDifferently() {
        assertEquals("authorization_required", GmailRequestPolicy.failureCode(401))
        assertEquals("permission_denied", GmailRequestPolicy.failureCode(403))
        assertFalse(GmailRequestPolicy.retryable(401))
        assertFalse(GmailRequestPolicy.retryable(403))
        assertTrue(GmailRequestPolicy.retryable(429))
        assertTrue(GmailRequestPolicy.retryable(503))
    }

    @Test
    fun refreshRotationPreservesPreviousWhenProviderOmitsRotation() {
        assertEquals("old", OAuthRefreshRotationPolicy.effectiveRefreshToken(null, "old"))
        assertEquals("old", OAuthRefreshRotationPolicy.effectiveRefreshToken("", "old"))
        assertEquals("new", OAuthRefreshRotationPolicy.effectiveRefreshToken("new", "old"))
        assertTrue(OAuthRefreshRotationPolicy.shouldRevokeRefreshFailure(400, "invalid_grant"))
        assertFalse(OAuthRefreshRotationPolicy.shouldRevokeRefreshFailure(500, "invalid_grant"))
    }

    @Test
    fun providerStatusPolicySeparatesPermanentAndRetryableFailures() {
        assertEquals("authorization_required", ConnectorHttpFailurePolicy.classify(401).code)
        assertEquals("permission_denied", ConnectorHttpFailurePolicy.classify(403).code)
        assertEquals("rate_limited", ConnectorHttpFailurePolicy.classify(429).code)
        assertTrue(ConnectorHttpFailurePolicy.classify(429).retryable)
        assertEquals("provider_unavailable", ConnectorHttpFailurePolicy.classify(503).code)
        assertTrue(ConnectorHttpFailurePolicy.classify(503).retryable)
        assertFalse(ConnectorHttpFailurePolicy.classify(400).retryable)
        assertEquals("permission_denied", ConnectorHttpFailurePolicy.classifyTelegram(200, "Forbidden: bot was blocked").code)
        assertEquals("authorization_required", ConnectorHttpFailurePolicy.classifyTelegram(200, "Unauthorized: invalid token").code)
        assertEquals("rate_limited", ConnectorHttpFailurePolicy.classifyTelegram(200, "Too Many Requests").code)
    }

    @Test
    fun boxRequiresTheActuallyReturnedReadScope() {
        assertTrue(BoxScopePolicy.accepts(setOf(BoxConnector.ROOT_READONLY), BoxConnector.ROOT_READONLY))
        assertFalse(BoxScopePolicy.accepts(emptySet(), BoxConnector.ROOT_READONLY))
        assertFalse(BoxScopePolicy.accepts(setOf("item_read"), BoxConnector.ROOT_READONLY))
    }

    @Test
    fun iftttOnlyTreatsHttpSuccessAsSuccess() {
        assertTrue(IftttTriggerResponsePolicy.isSuccessful(200))
        assertTrue(IftttTriggerResponsePolicy.isSuccessful(204))
        assertFalse(IftttTriggerResponsePolicy.isSuccessful(400))
        assertFalse(IftttTriggerResponsePolicy.isSuccessful(503))
    }

    @Test
    fun microsoftAllowsExactlyOneReplayAfterUnauthorized() {
        assertTrue(MicrosoftUnauthorizedRetryPolicy.shouldRefreshAndReplay(401, false))
        assertFalse(MicrosoftUnauthorizedRetryPolicy.shouldRefreshAndReplay(401, true))
        assertFalse(MicrosoftUnauthorizedRetryPolicy.shouldRefreshAndReplay(403, false))
    }
}
