package com.airi.assistant.connector.oauth.engine

import com.airi.assistant.connector.oauth.OAuthCallbackUriPolicy
import com.airi.assistant.connector.oauth.engine.FakeOAuthTransport.Reply
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class PkceEngineTest {
    private fun query(url: String): Map<String, String> =
        URI(url).rawQuery.split("&").associate {
            val (k, v) = it.split("=", limit = 2)
            URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
        }

    @Test fun authorization_url_carries_pkce_state_and_no_secret() {
        val url = PkceAuthorizationUrl.build(
            PkceProviderSpecs.gitlab, "cid", "https://h.example/oauth/callback", "st", "chal", setOf("read_user", "read_api"),
        )
        assertTrue(url.startsWith("https://gitlab.com/oauth/authorize?"))
        val q = query(url)
        assertEquals("code", q["response_type"])
        assertEquals("S256", q["code_challenge_method"])
        assertEquals("chal", q["code_challenge"])
        assertEquals("st", q["state"])
        assertEquals("https://h.example/oauth/callback", q["redirect_uri"])
        assertEquals("read_api read_user", q["scope"])
        assertFalse(q.keys.any { it.contains("secret") || it == "code_verifier" })
    }

    @Test fun slack_uses_user_scope_comma_separated() {
        val q = query(PkceAuthorizationUrl.build(PkceProviderSpecs.slack, "c", "airi://oauth/callback", "s", "ch", setOf("users:read", "channels:read")))
        assertEquals("channels:read,users:read", q["user_scope"])
        assertNull(q["scope"])
    }

    @Test fun dropbox_requests_offline_access() {
        val q = query(PkceAuthorizationUrl.build(PkceProviderSpecs.dropbox, "c", "airi://oauth/callback", "s", "ch", setOf("files.metadata.read")))
        assertEquals("offline", q["token_access_type"])
    }

    @Test fun redirect_follows_each_providers_documented_rule() {
        val host = "airi-app.web.app"
        assertEquals(OAuthRedirectResolver.Resolution.Uri("airi://oauth/callback"), OAuthRedirectResolver.resolve(PkceProviderSpecs.slack, "", false))
        assertEquals(OAuthRedirectResolver.Resolution.AppLinkHostRequired, OAuthRedirectResolver.resolve(PkceProviderSpecs.linear, "", true))
        assertEquals(OAuthRedirectResolver.Resolution.Uri("https://$host/oauth/callback"), OAuthRedirectResolver.resolve(PkceProviderSpecs.linear, host, false))
        assertEquals(OAuthRedirectResolver.Resolution.AppLinkHostRequired, OAuthRedirectResolver.resolve(PkceProviderSpecs.airtable, "", true))
        // unverified providers: debug may fall back to the custom scheme, release may not
        assertEquals(OAuthRedirectResolver.Resolution.AppLinkHostRequired, OAuthRedirectResolver.resolve(PkceProviderSpecs.zoom, "", false))
        assertEquals(OAuthRedirectResolver.Resolution.Uri("airi://oauth/callback"), OAuthRedirectResolver.resolve(PkceProviderSpecs.zoom, "", true))
    }

    @Test fun redirect_host_must_be_a_plain_hostname() {
        listOf("", "https://x.web.app", "x.web.app/path", "x.web.app:8080", "u@x.web.app", "airi-oauth.invalid", "localhost", "a b.com")
            .forEach { assertFalse("'$it' must be rejected", OAuthRedirectResolver.isPlainHost(it)) }
        assertTrue(OAuthRedirectResolver.isPlainHost("airi-app.web.app"))
    }

    @Test fun app_link_callback_requires_the_configured_host_and_exact_path() {
        val host = "airi-app.web.app"
        assertTrue(OAuthCallbackUriPolicy.accepts("https", host, "/oauth/callback", null, host))
        assertFalse(OAuthCallbackUriPolicy.accepts("https", host, "/callback", null, host))
        assertFalse(OAuthCallbackUriPolicy.accepts("https", host, "/oauth/callback/x", null, host))
        assertFalse(OAuthCallbackUriPolicy.accepts("https", "evil.example", "/oauth/callback", null, host))
        assertFalse(OAuthCallbackUriPolicy.accepts("http", host, "/oauth/callback", null, host))
        assertFalse(OAuthCallbackUriPolicy.accepts("https", host, "/oauth/callback", "frag", host))
        assertFalse(OAuthCallbackUriPolicy.accepts("https", "airi-oauth.invalid", "/oauth/callback", null, "airi-oauth.invalid"))
        assertTrue(OAuthCallbackUriPolicy.accepts("airi", "oauth", "/callback", null, ""))
        // single source of truth for the path
        assertEquals(OAuthRedirectResolver.APP_LINK_PATH, OAuthCallbackUriPolicy.APP_LINK_PATH)
    }

    private val transport = FakeOAuthTransport()
    private val exchanger = PkceCodeExchanger(transport) { 5_000L }

    @Test fun exchange_sends_verifier_and_never_a_secret() {
        val spec = PkceProviderSpecs.linear
        transport.script(spec.tokenUrl, Reply.Http(200, """{"access_token":"AT","expires_in":86399,"refresh_token":"RT","scope":"read","token_type":"Bearer"}"""))
        val r = runBlocking { exchanger.exchange(spec, "cid", "https://h/oauth/callback", "CODE", "VERIFIER") } as CodeExchangeResult.Success
        val form = transport.calls.single().second
        assertEquals("VERIFIER", form["code_verifier"])
        assertEquals("authorization_code", form["grant_type"])
        assertFalse(form.keys.any { it.contains("secret") })
        assertEquals(setOf("read"), r.tokens.grantedScopes)
        assertEquals(5_000L + 86_399_000L, r.tokens.expiresAtMs)
    }

    @Test fun slack_user_token_is_unwrapped_from_authed_user() {
        val spec = PkceProviderSpecs.slack
        transport.script(spec.tokenUrl, Reply.Http(200, """{"ok":true,"access_token":"xoxb-BOT","authed_user":{"id":"U1","access_token":"xoxp-USER","scope":"channels:read,users:read"}}"""))
        val r = runBlocking { exchanger.exchange(spec, "c", "airi://oauth/callback", "C", "V") } as CodeExchangeResult.Success
        assertEquals("xoxp-USER", r.tokens.accessToken)
        assertEquals(setOf("channels:read", "users:read"), r.tokens.grantedScopes)
    }

    @Test fun slack_ok_false_is_a_rejection_even_with_http_200() {
        val spec = PkceProviderSpecs.slack
        transport.script(spec.tokenUrl, Reply.Http(200, """{"ok":false,"error":"invalid_code"}"""))
        val r = runBlocking { exchanger.exchange(spec, "c", "airi://oauth/callback", "C", "V") } as CodeExchangeResult.Failure
        assertEquals("token_exchange_rejected", r.code)
        assertFalse(r.retryable)
    }

    @Test fun exchange_failure_codes_never_echo_provider_text() {
        val spec = PkceProviderSpecs.gitlab
        transport.script(spec.tokenUrl, Reply.Http(400, """{"error":"invalid_grant","error_description":"SECRET-DETAIL"}"""))
        val r = runBlocking { exchanger.exchange(spec, "c", "r", "C", "V") } as CodeExchangeResult.Failure
        assertFalse(r.toString().contains("SECRET-DETAIL"))
        transport.script(spec.tokenUrl, Reply.Http(503, ""))
        assertTrue((runBlocking { exchanger.exchange(spec, "c", "r", "C", "V") } as CodeExchangeResult.Failure).retryable)
        transport.script(spec.tokenUrl, Reply.Offline)
        assertTrue((runBlocking { exchanger.exchange(spec, "c", "r", "C", "V") } as CodeExchangeResult.Failure).retryable)
    }

    @Test fun every_spec_is_https_and_uniquely_identified() {
        val all = PkceProviderSpecs.all
        assertEquals(all.size, all.map { it.connectorId }.toSet().size)
        all.forEach {
            assertTrue(it.authorizeUrl.startsWith("https://"))
            assertTrue(it.tokenUrl.startsWith("https://"))
        }
    }

    @Test fun dropbox_refresh_without_secret_stays_disabled_until_verified() {
        assertFalse(PkceProviderSpecs.dropbox.refreshWithoutSecret)
    }
}
