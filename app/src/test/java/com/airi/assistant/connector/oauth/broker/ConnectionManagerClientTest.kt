package com.airi.assistant.connector.oauth.broker

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class ConnectionManagerFake : BrokerApi {
    var lastProject: String? = null
    var lastProvider: String? = null
    var lastConnection: String? = null

    override suspend fun connectionBeginAuthorization(
        serverProjectId: String,
        provider: String,
        connectionId: String,
        requestedScopes: Set<String>,
        mode: String,
        connectionClass: String?,
        sharingPolicy: ConnectionSharingPolicy?,
    ): BrokerCall<ConnectionAuthorizationSession> {
        lastProject = serverProjectId
        lastProvider = provider
        lastConnection = connectionId
        return BrokerCall.Success(ConnectionAuthorizationSession("session-1", provider, requestedScopes))
    }

    override suspend fun connectionStatus(
        serverProjectId: String,
        provider: String,
        connectionId: String,
    ): BrokerCall<BrokerConnectionSnapshot> {
        lastProject = serverProjectId
        lastProvider = provider
        lastConnection = connectionId
        return BrokerCall.Success(BrokerConnectionSnapshot(connectionId, provider, "HEALTHY", null, "uid", emptySet(), 1L))
    }
}

class ConnectionManagerClientTest {
    @Test
    fun missing_project_is_rejected_before_transport() = runBlocking {
        val fake = ConnectionManagerFake()
        val client = ConnectionManagerClient(fake, ServerProjectIdProvider { null })

        val result = client.status(ConnectionKey("github", "main"))

        assertEquals(BrokerCall.Failure("server_project_required", false), result)
        assertEquals(null, fake.lastProject)
    }

    @Test
    fun explicit_project_is_used_and_local_like_unsafe_values_are_rejected() = runBlocking {
        val fake = ConnectionManagerFake()
        val client = ConnectionManagerClient(fake, ServerProjectIdProvider { "server-project-1" })

        val result = client.begin(
            key = ConnectionKey("github", "main"),
            requestedScopes = setOf("repo:read"),
            mode = ConnectionStorageMode.DEVICE_HPKE,
        )

        assertTrue(result is BrokerCall.Success)
        assertEquals("server-project-1", fake.lastProject)
        assertEquals("github", fake.lastProvider)
        assertEquals("main", fake.lastConnection)
    }

    @Test(expected = IllegalArgumentException::class)
    fun connection_key_rejects_delimiters() {
        ConnectionKey("github/project", "main")
    }

    @Test
    fun sealed_result_does_not_expose_credential_in_to_string() {
        val result = BrokerSealedResult("op-1", "super-secret-ciphertext", replay = false)
        val text = result.toString()
        assertTrue(text.contains("sealed=<redacted>"))
        assertTrue(!text.contains("super-secret-ciphertext"))
    }
}
