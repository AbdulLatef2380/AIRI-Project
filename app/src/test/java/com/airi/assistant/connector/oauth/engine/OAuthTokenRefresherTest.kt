package com.airi.assistant.connector.oauth.engine

import com.airi.assistant.connector.oauth.engine.FakeOAuthTransport.Reply
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OAuthTokenRefresherTest {
    private val cfg = PublicClientRefreshConfig("client-1", "https://p.test/token")
    private var now = 10_000_000L
    private val vault = InMemoryOAuthTokenVault()
    private val transport = FakeOAuthTransport()
    private val refresher = OAuthTokenRefresher(vault, transport) { now }
    private val key = "github:1"

    private fun expired(rt: String? = "RT1", refreshExp: Long? = null) =
        OAuthTokenSet("AT0", rt, expiresAtMs = now - 1, refreshExpiresAtMs = refreshExp, grantedScopes = setOf("a"))

    private fun ok(at: String, rt: String?): Reply.Http {
        val refresh = if (rt == null) "" else ",\"refresh_token\":\"$rt\""
        return Reply.Http(200, "{\"access_token\":\"$at\",\"expires_in\":3600$refresh}")
    }

    @Test fun valid_token_is_returned_without_network() {
        vault.write(key, OAuthTokenSet("AT0", "RT1", expiresAtMs = now + 3_600_000))
        val r = runBlocking { refresher.validAccessToken(key, cfg) } as AccessTokenResult.Ready
        assertEquals("AT0", r.accessToken)
        assertTrue(transport.calls.isEmpty())
    }

    @Test fun missing_session_needs_reauth() {
        assertEquals(AccessTokenResult.NeedsReauth, runBlocking { refresher.validAccessToken(key, cfg) })
    }

    @Test fun rotated_refresh_token_is_persisted_before_use() {
        vault.write(key, expired())
        transport.script(cfg.tokenUrl, ok("AT1", "RT2"))
        val r = runBlocking { refresher.validAccessToken(key, cfg) } as AccessTokenResult.Ready
        assertEquals("AT1", r.accessToken)
        assertEquals("RT2", vault.read(key)?.refreshToken)
        assertEquals(setOf("a"), vault.read(key)?.grantedScopes)
        assertEquals("RT1", transport.calls.single().second["refresh_token"])
    }

    @Test fun non_rotating_provider_keeps_old_refresh_token() {
        vault.write(key, expired())
        transport.script(cfg.tokenUrl, ok("AT1", null))
        runBlocking { refresher.validAccessToken(key, cfg) }
        assertEquals("RT1", vault.read(key)?.refreshToken)
    }

    @Test fun concurrent_callers_spend_the_refresh_token_once() {
        vault.write(key, expired())
        transport.script(cfg.tokenUrl, ok("AT1", "RT2"))
        val results = runBlocking {
            (1..5).map { async { refresher.validAccessToken(key, cfg) } }.awaitAll()
        }
        assertTrue(results.all { it is AccessTokenResult.Ready && it.accessToken == "AT1" })
        assertEquals(1, transport.calls.size)
    }

    @Test fun invalid_grant_needs_reauth_and_keeps_vault_untouched() {
        val before = expired()
        vault.write(key, before)
        transport.script(cfg.tokenUrl, Reply.Http(200, """{"error":"bad_refresh_token"}"""))
        assertEquals(AccessTokenResult.NeedsReauth, runBlocking { refresher.validAccessToken(key, cfg) })
        assertEquals(before, vault.read(key))
    }

    @Test fun slack_terminal_errors_need_reauth() {
        for (error in listOf("invalid_refresh_token", "token_revoked", "account_inactive")) {
            vault.write(key, expired())
            transport.script(cfg.tokenUrl, Reply.Http(200, """{"ok":false,"error":"$error"}"""))
            assertEquals(error, AccessTokenResult.NeedsReauth, runBlocking { refresher.validAccessToken(key, cfg) })
        }
    }

    @Test fun lost_response_is_transient_and_keeps_refresh_token() {
        val before = expired()
        vault.write(key, before)
        transport.script(cfg.tokenUrl, Reply.Offline)
        assertEquals(AccessTokenResult.Transient(), runBlocking { refresher.validAccessToken(key, cfg) })
        assertEquals(before, vault.read(key))
    }

    @Test fun expired_refresh_token_needs_reauth_without_network() {
        vault.write(key, expired(refreshExp = now - 1))
        assertEquals(AccessTokenResult.NeedsReauth, runBlocking { refresher.validAccessToken(key, cfg) })
        assertTrue(transport.calls.isEmpty())
    }

    @Test fun persist_failure_is_reported_not_hidden() {
        val failing = object : OAuthTokenVault {
            val inner = InMemoryOAuthTokenVault().also { it.write(key, expired()) }
            override fun read(connectionKey: String) = inner.read(connectionKey)
            override fun write(connectionKey: String, tokens: OAuthTokenSet) = false
            override fun clear(connectionKey: String) = inner.clear(connectionKey)
        }
        transport.script(cfg.tokenUrl, ok("AT1", "RT2"))
        val r = runBlocking { OAuthTokenRefresher(failing, transport) { now }.validAccessToken(key, cfg) }
        assertEquals(AccessTokenResult.StorageFailed, r)
    }

    @Test fun token_json_roundtrip() {
        val t = OAuthTokenSet("A", "R", "bearer", 5L, 9L, setOf("x", "y"))
        assertEquals(t, OAuthTokenSet.fromJson(t.toJson()))
    }
}
