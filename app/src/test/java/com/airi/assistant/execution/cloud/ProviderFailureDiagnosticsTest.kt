package com.airi.assistant.execution.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderFailureDiagnosticsTest {
    @Test
    fun extractsGoogleMessageAndRemovesSecretsAndUrls() {
        val body = """{"error":{"code":400,"message":"Function call `FC1` in the `1.` content block is missing a `thought_signature`. See https://ai.google.dev/x?key=AIzaSyA1234567890abcdefghijklmnop","status":"INVALID_ARGUMENT"}}"""

        val reason = ProviderFailureDiagnostics.extractReason(body)

        assertTrue(reason.contains("missing a `thought_signature`"))
        assertFalse(reason.contains("AIza"))
        assertFalse(reason.contains("https://"))
    }

    @Test
    fun consumeReturnsTheReasonOnce() {
        ProviderFailureDiagnostics.record(400, """{"error":{"message":"bad"}}""")

        assertEquals("HTTP 400: bad", ProviderFailureDiagnostics.consume())
        assertEquals("", ProviderFailureDiagnostics.consume())
    }
}
