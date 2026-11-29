package com.airi.assistant.connector.oauth.engine

import com.airi.assistant.connector.oauth.engine.FakeOAuthTransport.Reply
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceFlowEngineTest {
    private val config = DeviceFlowProviderConfig("test", "client-1", "https://p.test/device", "https://p.test/token")
    private var now = 1_000_000L
    private val sleeps = mutableListOf<Long>()
    private val transport = FakeOAuthTransport()
    private val engine = DeviceFlowEngine(transport, clock = { now }, sleep = { sleeps += it; now += it })

    private fun deviceOk(expiresIn: Int = 900, interval: Int = 5) = Reply.Http(
        200,
        """{"device_code":"DC","user_code":"ABCD-1234","verification_uri":"https://p.test/activate","expires_in":$expiresIn,"interval":$interval}""",
    )

    private fun pending() = Reply.Http(200, """{"error":"authorization_pending"}""")
    private fun tokenOk() = Reply.Http(200, """{"access_token":"AT","token_type":"bearer","expires_in":28800,"refresh_token":"RT","refresh_token_expires_in":15897600,"scope":""}""")

    private fun begin(): DeviceAuthorization {
        transport.script(config.deviceCodeUrl, deviceOk())
        return (runBlocking { engine.begin(config) } as DeviceFlowResult.Success).value
    }

    @Test fun begin_sends_client_id_and_no_scope_when_empty() {
        begin()
        val form = transport.calls.single().second
        assertEquals(mapOf("client_id" to "client-1"), form)
    }

    @Test fun begin_rejects_non_https_verification_uri() {
        transport.script(config.deviceCodeUrl, Reply.Http(200, """{"device_code":"DC","user_code":"U","verification_uri":"http://evil.test","expires_in":900}"""))
        val r = runBlocking { engine.begin(config) }
        assertEquals(DeviceFlowResult.Failure(DeviceFlowFailure.MALFORMED_RESPONSE, 200), r)
    }

    @Test fun begin_maps_device_flow_disabled() {
        transport.script(config.deviceCodeUrl, Reply.Http(200, """{"error":"device_flow_disabled"}"""))
        val r = runBlocking { engine.begin(config) } as DeviceFlowResult.Failure
        assertEquals(DeviceFlowFailure.DEVICE_FLOW_DISABLED, r.reason)
    }

    @Test fun polls_after_interval_and_succeeds_after_pending() {
        val auth = begin()
        transport.script(config.tokenUrl, pending(), pending(), tokenOk())
        val r = runBlocking { engine.awaitToken(config, auth) } as DeviceFlowResult.Success
        assertEquals(listOf(5000L, 5000L, 5000L), sleeps)
        assertEquals("AT", r.value.accessToken)
        assertEquals("RT", r.value.refreshToken)
        assertEquals(now + 28800_000L, r.value.expiresAtMs)
        val poll = transport.calls.last().second
        assertEquals(DeviceFlowEngine.DEVICE_GRANT, poll["grant_type"])
        assertEquals("DC", poll["device_code"])
    }

    @Test fun slow_down_adds_five_seconds() {
        val auth = begin()
        transport.script(config.tokenUrl, Reply.Http(200, """{"error":"slow_down"}"""), tokenOk())
        runBlocking { engine.awaitToken(config, auth) }
        assertEquals(listOf(5000L, 10000L), sleeps)
    }

    @Test fun access_denied_is_terminal() {
        val auth = begin()
        transport.script(config.tokenUrl, Reply.Http(200, """{"error":"access_denied"}"""))
        val r = runBlocking { engine.awaitToken(config, auth) } as DeviceFlowResult.Failure
        assertEquals(DeviceFlowFailure.ACCESS_DENIED, r.reason)
        assertFalse(r.reason.retryable)
    }

    @Test fun provider_expired_token_is_terminal() {
        val auth = begin()
        transport.script(config.tokenUrl, Reply.Http(200, """{"error":"expired_token"}"""))
        val r = runBlocking { engine.awaitToken(config, auth) } as DeviceFlowResult.Failure
        assertEquals(DeviceFlowFailure.EXPIRED, r.reason)
    }

    @Test fun local_deadline_stops_polling_without_calling_provider() {
        transport.script(config.deviceCodeUrl, deviceOk(expiresIn = 8, interval = 5))
        val auth = (runBlocking { engine.begin(config) } as DeviceFlowResult.Success).value
        transport.script(config.tokenUrl, pending(), pending())
        val r = runBlocking { engine.awaitToken(config, auth) } as DeviceFlowResult.Failure
        assertEquals(DeviceFlowFailure.EXPIRED, r.reason)
        assertTrue(transport.calls.count { it.first == config.tokenUrl } <= 1)
    }

    @Test fun tolerates_transient_network_errors_then_gives_up() {
        val auth = begin()
        transport.script(config.tokenUrl, Reply.Offline, tokenOk())
        assertTrue(runBlocking { engine.awaitToken(config, auth) } is DeviceFlowResult.Success)

        val auth2 = begin()
        transport.script(config.tokenUrl, Reply.Offline, Reply.Offline, Reply.Offline)
        val r = runBlocking { engine.awaitToken(config, auth2) } as DeviceFlowResult.Failure
        assertEquals(DeviceFlowFailure.NETWORK_ERROR, r.reason)
    }

    @Test fun secrets_are_redacted_in_toString() {
        val auth = begin()
        assertFalse(auth.toString().contains("DC"))
        assertFalse(auth.toString().contains("ABCD-1234"))
        val tokens = OAuthTokenSet("SECRET-AT", "SECRET-RT")
        assertFalse(tokens.toString().contains("SECRET"))
        assertFalse(OAuthHttpResponse(200, "SECRET").toString().contains("SECRET"))
    }

    @Test fun github_config_requires_real_client_id() {
        assertEquals(null, OAuthProviderConfigs.githubDeviceFlow(""))
        assertEquals(null, OAuthProviderConfigs.githubDeviceFlow("GITHUB_CLIENT_ID_PLACEHOLDER"))
        assertEquals("Iv1.abc", OAuthProviderConfigs.githubDeviceFlow("Iv1.abc")?.clientId)
    }
}
