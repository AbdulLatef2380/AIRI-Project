package com.airi.assistant.connector.oauth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OAuthPkcePolicyTest {
    private val challenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM" // 43 chars

    @Test
    fun pkceS256WithStateIsAccepted() {
        val url = "https://p.example/auth?client_id=x&state=abc&code_challenge=$challenge&code_challenge_method=S256&redirect_uri=airi%3A%2F%2Foauth%2Fcallback"
        assertNull(OAuthPkcePolicy.violation(url))
        assertTrue(OAuthPkcePolicy.isCompliant(url))
    }

    @Test
    fun plainChallengeMethodIsRejected() {
        val url = "https://p.example/auth?state=abc&code_challenge=$challenge&code_challenge_method=plain"
        assertEquals("code_challenge_method must be S256", OAuthPkcePolicy.violation(url))
    }

    @Test
    fun customSchemeWithoutPkceIsRejected() {
        val url = "https://p.example/auth?state=abc&redirect_uri=airi%3A%2F%2Foauth%2Fcallback"
        assertNotNull(OAuthPkcePolicy.violation(url))
    }

    @Test
    fun verifiedHttpsAppLinkWithoutPkceIsAccepted() {
        val url = "https://p.example/auth?state=abc&redirect_uri=https%3A%2F%2Fairi.example%2Foauth%2Fcallback"
        assertNull(OAuthPkcePolicy.violation(url))
    }

    @Test
    fun missingOrDuplicateStateIsRejected() {
        assertEquals("missing state", OAuthPkcePolicy.violation("https://p.example/auth?code_challenge=$challenge&code_challenge_method=S256"))
        assertEquals("duplicate state", OAuthPkcePolicy.violation("https://p.example/auth?state=a&state=b&code_challenge=$challenge&code_challenge_method=S256"))
    }

    @Test
    fun malformedChallengeIsRejected() {
        assertEquals("code_challenge is malformed", OAuthPkcePolicy.violation("https://p.example/auth?state=a&code_challenge=short&code_challenge_method=S256"))
    }

    @Test
    fun verifierPresenceCheck() {
        assertTrue(OAuthPkcePolicy.hasVerifier("abc"))
        assertFalse(OAuthPkcePolicy.hasVerifier(null))
        assertFalse(OAuthPkcePolicy.hasVerifier(" "))
    }
}
