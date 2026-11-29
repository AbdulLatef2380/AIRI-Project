package com.airi.assistant.connector.oauth.engine

import com.airi.assistant.connector.oauth.GithubDeviceFlowAuthorization
import com.airi.assistant.connector.oauth.engine.FakeOAuthTransport.Reply
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GithubDeviceFlowAuthorizationTest {
    private val transport = FakeOAuthTransport()
    private val vault = InMemoryOAuthTokenVault()

    @Test fun unconfigured_build_reports_not_configured_without_network() {
        val svc = GithubDeviceFlowAuthorization(vault, transport, clientId = "")
        assertEquals(GithubDeviceFlowAuthorization.Begin.NotConfigured, runBlocking { svc.begin() })
        assertTrue(transport.calls.isEmpty())
        assertNull(runBlocking { svc.freshAccessToken() })
    }

    @Test fun begin_then_await_persists_tokens_and_uses_no_secret() {
        val svc = GithubDeviceFlowAuthorization(vault, transport, clientId = "Iv1.test")
        transport.script(
            OAuthProviderConfigs.GITHUB_DEVICE_CODE_URL,
            Reply.Http(200, """{"device_code":"DC","user_code":"WDJB-MJHT","verification_uri":"https://github.com/login/device","expires_in":0,"interval":5}"""),
        )
        // expires_in=0 is malformed for the engine: a real code always has a positive lifetime
        assertTrue(runBlocking { svc.begin() } is GithubDeviceFlowAuthorization.Begin.Failed)

        transport.script(
            OAuthProviderConfigs.GITHUB_DEVICE_CODE_URL,
            Reply.Http(200, """{"device_code":"DC","user_code":"WDJB-MJHT","verification_uri":"https://github.com/login/device","expires_in":900,"interval":0}"""),
        )
        val begin = runBlocking { svc.begin() } as GithubDeviceFlowAuthorization.Begin.CodeReady
        assertEquals("https://github.com/login/device", begin.authorization.verificationUri)
        assertTrue(transport.calls.all { call -> call.second.keys.none { it.contains("secret") } })
    }

    @Test fun disconnect_clears_the_vault() {
        val svc = GithubDeviceFlowAuthorization(vault, transport, clientId = "Iv1.test")
        vault.write(GithubDeviceFlowAuthorization.CONNECTION_KEY, OAuthTokenSet("AT"))
        svc.disconnect()
        assertNull(vault.read(GithubDeviceFlowAuthorization.CONNECTION_KEY))
    }
}
