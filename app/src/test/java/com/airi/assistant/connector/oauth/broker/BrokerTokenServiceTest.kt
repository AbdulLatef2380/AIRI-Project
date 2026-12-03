package com.airi.assistant.connector.oauth.broker

import com.airi.assistant.connector.oauth.engine.InMemoryOAuthTokenVault
import com.airi.assistant.connector.oauth.engine.OAuthTokenSet
import com.airi.assistant.connector.oauth.engine.OAuthTokenVault
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** Fake HPKE: "sealing" only records the info it was bound to, so binding mismatches fail like the real thing. */
private class FakeKey(val id: String) : BrokerDeviceKey {
    override val publicKeyB64Url = "pub-$id"
    override fun open(sealed: ByteArray, info: ByteArray): ByteArray? {
        val text = String(sealed, Charsets.UTF_8)
        val sep = text.indexOf('\n')
        if (sep < 0) return null
        val boundInfo = Base64.getDecoder().decode(text.substring(0, sep))
        return if (boundInfo.contentEquals(info)) text.substring(sep + 1).toByteArray() else null
    }
    override fun serialize() = id
}
private class FakeKeys : BrokerDeviceKeyFactory {
    var n = 0
    override fun generate() = FakeKey("k${++n}")
    override fun restore(serialized: String): BrokerDeviceKey? = if (serialized == "lost") null else FakeKey(serialized)
}

private fun sealFor(info: ByteArray, json: JSONObject): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(
        (Base64.getEncoder().encodeToString(info) + "\n" + json.toString()).toByteArray(),
    )

private class ScriptedApi(val onRefresh: suspend (op: String, rt: String) -> BrokerCall<BrokerSealedResult>) : BrokerApi {
    val refreshOps = mutableListOf<String>()
    val refreshTokensSent = mutableListOf<String>()
    var exchange: (suspend (op: String, code: String) -> BrokerCall<BrokerSealedResult>)? = null
    val exchangeOps = mutableListOf<String>()
    val acks = mutableListOf<String>()
    val events = mutableListOf<String>()
    override suspend fun exchange(provider: String, operationId: String, connectionId: String, code: String, codeVerifier: String?, redirectUri: String, devicePublicKey: String): BrokerCall<BrokerSealedResult> {
        exchangeOps += operationId
        return exchange!!.invoke(operationId, code)
    }
    override suspend fun refresh(provider: String, operationId: String, connectionId: String, refreshToken: String, devicePublicKey: String): BrokerCall<BrokerSealedResult> {
        refreshOps += operationId; refreshTokensSent += refreshToken
        return onRefresh(operationId, refreshToken)
    }
    override suspend fun revoke(provider: String, token: String, tokenTypeHint: String?) = BrokerCall.Success(true)
    override suspend fun ack(operationId: String): BrokerCall<Unit> { acks += operationId; events += "ack"; return BrokerCall.Success(Unit) }
}

class BrokerTokenServiceTest {
    private val spec = BrokerProviderSpecs.box           // rotating refresh token
    private val key = "box"
    private var now = 10_000_000L
    private val vault = InMemoryOAuthTokenVault()
    private val keys = FakeKeys()
    private val pending = InMemoryBrokerPendingStore()
    private var ops = 0
    private fun newOp() = "00000000-0000-4000-8000-" + (++ops).toString().padStart(12, '0')

    private fun expired(rt: String = "RT1") = OAuthTokenSet("AT0", rt, expiresAtMs = now - 1, grantedScopes = setOf("root_readonly"))
    private fun service(api: BrokerApi, vault: OAuthTokenVault = this.vault, uid: String? = "uid-1") =
        BrokerTokenService(api, keys, pending, vault, { uid }, { "server-project-1" }, { now }, ::newOp)

    /** Seals what the real server would: bound to the exact operation, tenant, identity and fingerprint. */
    private fun sealedFor(kind: String, op: String, secretSent: String, body: JSONObject): BrokerCall<BrokerSealedResult> {
        val info = BrokerCanonical.sealInfo(kind, "uid-1", "server-project-1", spec.connectorId, key, op, BrokerCanonical.fingerprint(secretSent))
        return BrokerCall.Success(BrokerSealedResult(op, sealFor(info, body), replay = false))
    }
    private fun tokens(at: String, rt: String) = JSONObject().put("access_token", at).put("refresh_token", rt).put("expires_in", 3600).put("scope", "root_readonly")

    @Test fun refresh_commits_the_rotated_token_before_acknowledging_or_returning() {
        vault.write(key, expired("RT1"))
        lateinit var api: ScriptedApi
        val recording = object : OAuthTokenVault by vault {
            override fun write(connectionKey: String, tokens: OAuthTokenSet): Boolean { api.events += "write"; return vault.write(connectionKey, tokens) }
        }
        api = ScriptedApi { op, rt -> sealedFor("refresh", op, rt, tokens("AT1", "RT2")) }
        val out = runBlocking { service(api, recording).validAccessToken(spec, key) } as BrokerOutcome.Ready
        assertEquals("AT1", out.accessToken)
        assertEquals(listOf("write", "ack"), api.events)
        assertEquals("RT2", vault.read(key)!!.refreshToken)
        assertNull(pending.load("refresh", key))
    }

    @Test fun lost_response_is_recovered_by_retrying_the_same_operation_id() {
        vault.write(key, expired("RT1"))
        var attempt = 0
        val api = ScriptedApi { op, rt ->
            if (++attempt == 1) BrokerCall.Failure("network_error", retryable = true, ambiguous = true)
            else sealedFor("refresh", op, rt, tokens("AT1", "RT2")) // server replays its sealed result
        }
        val svc = service(api)
        assertEquals(BrokerOutcome.Transient("network_error"), runBlocking { svc.validAccessToken(spec, key) })
        assertNotNull(pending.load("refresh", key))
        assertEquals("RT1", vault.read(key)!!.refreshToken)               // old token untouched until the new one is durable
        val out = runBlocking { svc.validAccessToken(spec, key) }
        assertTrue(out is BrokerOutcome.Ready)
        assertEquals(1, api.refreshOps.toSet().size)                       // SAME operationId both times
        assertEquals(listOf("RT1", "RT1"), api.refreshTokensSent)
    }

    @Test fun ambiguous_attempt_past_the_ttl_on_a_rotating_token_needs_reauth_but_a_clean_one_retries() {
        vault.write(key, expired("RT1"))
        val api = ScriptedApi { _, _ -> BrokerCall.Failure("network_error", retryable = true, ambiguous = true) }
        val svc = service(api)
        runBlocking { svc.validAccessToken(spec, key) }
        now += BrokerTokenService.RESULT_TTL_MS + 1
        assertEquals(BrokerOutcome.NeedsReauth, runBlocking { svc.validAccessToken(spec, key) })
        assertNull(pending.load("refresh", key))

        // A failure that provably never reached the provider leaves a "clean" pending op: safe to start over.
        vault.write(key, expired("RT1")); ops = 0
        val clean = ScriptedApi { _, _ -> BrokerCall.Failure("network_error", retryable = true, ambiguous = false) }
        val svc2 = service(clean)
        runBlocking { svc2.validAccessToken(spec, key) }
        now += BrokerTokenService.RESULT_TTL_MS + 1
        assertTrue(runBlocking { svc2.validAccessToken(spec, key) } is BrokerOutcome.Transient)
        assertEquals(2, clean.refreshOps.toSet().size)                      // a NEW operationId
    }

    @Test fun grant_rejected_means_reauth_for_refresh_and_a_plain_rejection_for_exchange() {
        vault.write(key, expired())
        val api = ScriptedApi { _, _ -> BrokerCall.Failure("grant_rejected", retryable = false) }
        assertEquals(BrokerOutcome.NeedsReauth, runBlocking { service(api).validAccessToken(spec, key) })
        assertNull(pending.load("refresh", key))
        api.exchange = { _, _ -> BrokerCall.Failure("grant_rejected", retryable = false) }
        assertEquals(BrokerOutcome.Rejected("grant_rejected"), runBlocking { service(api).exchange(spec, key, "CODE", null, "https://h/oauth/callback") })
        assertNull(pending.load("exchange", key))
    }

    @Test fun broker_or_client_configuration_problems_are_never_reported_as_user_reauth() {
        vault.write(key, expired())
        for (code in listOf("provider_rejected_client", "provider_not_configured", "broker_auth_rejected", "provider_not_enabled")) {
            val out = runBlocking { service(ScriptedApi { _, _ -> BrokerCall.Failure(code, retryable = false) }).validAccessToken(spec, key) }
            assertEquals(BrokerOutcome.Unavailable(code), out)
            assertNotNull(vault.read(key)!!.refreshToken)
        }
    }

    @Test fun storage_failure_keeps_the_pending_operation_and_does_not_acknowledge() {
        vault.write(key, expired("RT1"))
        val failing = object : OAuthTokenVault by vault {
            override fun write(connectionKey: String, tokens: OAuthTokenSet) = false
        }
        val api = ScriptedApi { op, rt -> sealedFor("refresh", op, rt, tokens("AT1", "RT2")) }
        assertEquals(BrokerOutcome.StorageFailed, runBlocking { service(api, failing).validAccessToken(spec, key) })
        assertTrue(api.acks.isEmpty())
        assertNotNull(pending.load("refresh", key))
        assertEquals("RT1", vault.read(key)!!.refreshToken)
    }

    @Test fun a_result_bound_to_another_user_or_server_project_cannot_be_opened() {
        vault.write(key, expired("RT1"))
        val api = ScriptedApi { op, rt ->
            val info = BrokerCanonical.sealInfo("refresh", "uid-1", "another-server-project", spec.connectorId, key, op, BrokerCanonical.fingerprint(rt))
            BrokerCall.Success(BrokerSealedResult(op, sealFor(info, tokens("AT-X", "RT-X")), false))
        }
        assertEquals(BrokerOutcome.NeedsReauth, runBlocking { service(api).validAccessToken(spec, key) }) // rotating token may be spent
        assertEquals("RT1", vault.read(key)!!.refreshToken)
    }

    @Test fun without_a_durable_pending_record_a_rotating_token_is_not_spent() {
        vault.write(key, expired())
        val api = ScriptedApi { _, _ -> error("must not be called") }
        val noStore = object : BrokerPendingStore {
            override fun load(kind: String, connectionId: String): PendingBrokerOperation? = null
            override fun save(op: PendingBrokerOperation) = false
            override fun clear(kind: String, connectionId: String) {}
        }
        val svc = BrokerTokenService(api, keys, noStore, vault, { "uid-1" }, { "server-project-1" }, { now }, ::newOp)
        assertEquals(BrokerOutcome.StorageFailed, runBlocking { svc.validAccessToken(spec, key) })
        assertTrue(api.refreshOps.isEmpty())
    }

    @Test fun signed_out_user_is_unavailable_not_reauth() {
        vault.write(key, expired())
        val api = ScriptedApi { _, _ -> error("must not be called") }
        assertEquals(BrokerOutcome.Unavailable("sign_in_required"), runBlocking { service(api, uid = null).validAccessToken(spec, key) })
    }

    @Test fun concurrent_callers_cause_exactly_one_refresh() = runBlocking {
        vault.write(key, expired("RT1"))
        val gate = CompletableDeferred<Unit>()
        val api = ScriptedApi { op, rt -> gate.await(); sealedFor("refresh", op, rt, tokens("AT1", "RT2")) }
        val svc = service(api)
        val a = async { svc.validAccessToken(spec, key) }
        val b = async { svc.validAccessToken(spec, key) }
        delay(50); gate.complete(Unit)
        assertTrue(a.await() is BrokerOutcome.Ready); assertTrue(b.await() is BrokerOutcome.Ready)
        assertEquals(1, api.refreshOps.size)
    }

    @Test fun valid_token_needs_no_network_and_missing_session_needs_reauth() {
        val api = ScriptedApi { _, _ -> error("must not be called") }
        assertEquals(BrokerOutcome.NeedsReauth, runBlocking { service(api).validAccessToken(spec, key) })
        vault.write(key, OAuthTokenSet("AT0", "RT1", expiresAtMs = now + 3_600_000))
        assertEquals("AT0", (runBlocking { service(api).validAccessToken(spec, key) } as BrokerOutcome.Ready).accessToken)
    }

    @Test fun exchange_persists_before_the_call_and_resumes_the_same_operation_after_a_kill() {
        var attempt = 0
        val api = ScriptedApi { _, _ -> error("unused") }
        api.exchange = { op, code ->
            if (++attempt == 1) BrokerCall.Failure("network_error", retryable = true, ambiguous = true)
            else sealedFor("exchange", op, code, tokens("AT1", "RT1"))
        }
        assertTrue(runBlocking { service(api).exchange(spec, key, "CODE", null, "https://h/oauth/callback") } is BrokerOutcome.Transient)
        val saved = pending.load("exchange", key)!!
        assertEquals("CODE", saved.code)
        // "process kill": a brand-new service instance resumes from the encrypted pending record.
        val resumed = runBlocking { service(api).resumeExchange(spec, key) }
        assertTrue(resumed is BrokerOutcome.Ready)
        assertEquals(saved.operationId, api.exchangeOps.last())
        assertEquals("AT1", vault.read(key)!!.accessToken)
        assertNull(pending.load("exchange", key))
        assertFalse(pending.toString().contains("CODE"))
    }

    @Test fun revoke_always_clears_local_state() {
        vault.write(key, expired())
        pending.save(PendingBrokerOperation("refresh", "box", key, "uid-1", "op", "fp", "k", now))
        runBlocking { service(ScriptedApi { _, _ -> error("unused") }).revoke(spec, key) }
        assertNull(vault.read(key)); assertNull(pending.load("refresh", key))
    }

    @Test fun secrets_never_appear_in_toString() {
        val ready = BrokerOutcome.Ready("SECRET-AT", setOf("s"))
        assertFalse(ready.toString().contains("SECRET-AT"))
        assertFalse(BrokerSealedResult("op", "SEALED-BYTES", false).toString().contains("SEALED-BYTES"))
        assertFalse(PendingBrokerOperation("exchange", "box", "box", "u", "op", "fp", "PRIVATE-KEY", 1, code = "CODE").toString().contains("PRIVATE-KEY"))
    }
}
