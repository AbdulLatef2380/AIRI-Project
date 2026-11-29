package com.airi.assistant.connector.oauth

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OAuthCallbackFeedbackLedgerTest {
    @Before fun setUp() = OAuthCallbackFeedbackLedger.resetForTest()
    @After fun tearDown() = OAuthCallbackFeedbackLedger.resetForTest()

    @Test
    fun firstClaimWinsAndReplayIsIgnored() {
        assertTrue(OAuthCallbackFeedbackLedger.claim("e1", eventTimestampMs = 1_000, nowMs = 2_000))
        assertFalse(OAuthCallbackFeedbackLedger.claim("e1", eventTimestampMs = 1_000, nowMs = 2_500))
    }

    @Test
    fun staleAndFutureEventsAreNeverShown() {
        assertFalse(OAuthCallbackFeedbackLedger.claim("old", eventTimestampMs = 0, nowMs = 10 * 60_000))
        assertFalse(OAuthCallbackFeedbackLedger.claim("future", eventTimestampMs = 5_000, nowMs = 1_000))
        // A rejected stale event must not consume the id.
        assertTrue(OAuthCallbackFeedbackLedger.claim("old", eventTimestampMs = 9 * 60_000, nowMs = 10 * 60_000))
    }

    @Test
    fun blankIdIsRejected() {
        assertFalse(OAuthCallbackFeedbackLedger.claim("", 1_000, 1_000))
    }

    @Test
    fun ledgerIsBounded() {
        repeat(200) { assertTrue(OAuthCallbackFeedbackLedger.claim("id$it", 1_000, 1_000)) }
        // The oldest ids were evicted; the newest are still remembered.
        assertFalse(OAuthCallbackFeedbackLedger.claim("id199", 1_000, 1_000))
        assertTrue(OAuthCallbackFeedbackLedger.claim("id0", 1_000, 1_000))
    }
}
