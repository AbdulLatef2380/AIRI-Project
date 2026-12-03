package com.airi.assistant.connector.oauth.broker

import java.util.UUID

/** A server-issued project scope. It is never derived from a local session id. */
fun interface ServerProjectIdProvider {
    fun currentServerProjectId(): String?
}

data class ConnectionAuthorizationSession(
    val sessionId: String,
    val provider: String,
    val requestedScopes: Set<String>,
)

data class ConnectionAuthorizationCompletion(
    val snapshot: BrokerConnectionSnapshot,
)

data class ConnectionMutationResult(
    val state: String,
    val alreadyDisconnected: Boolean,
)

data class ConnectionKey(
    val provider: String,
    val connectionId: String,
) {
    init {
        require(provider.isValidConnectionPart()) { "provider must be a non-empty safe identifier" }
        require(connectionId.isValidConnectionPart()) { "connectionId must be a non-empty safe identifier" }
    }
}

/**
 * Typed Android boundary for the unified server Connection Manager.
 *
 * This class owns tenant validation and maps transport failures to the closed
 * Broker vocabulary. Callers cannot accidentally omit serverProjectId or use
 * a local WorkspaceSession id as a server tenant.
 */
class ConnectionManagerClient(
    private val api: BrokerApi,
    private val projectIdProvider: ServerProjectIdProvider,
    private val devicePublicKey: () -> String? = { null },
) {
    suspend fun begin(
        key: ConnectionKey,
        requestedScopes: Set<String>,
        mode: ConnectionStorageMode,
        connectionClass: String? = null,
        sharingPolicy: ConnectionSharingPolicy? = null,
    ): BrokerCall<ConnectionAuthorizationSession> = callWithProject { project ->
        if (requestedScopes.any { !it.isValidScope() }) {
            return@callWithProject BrokerCall.Failure("invalid_scope_request", false)
        }
        api.connectionBeginAuthorization(
            project, key.provider, key.connectionId, requestedScopes,
            mode.wireValue, connectionClass, sharingPolicy,
        )
    }

    suspend fun complete(
        key: ConnectionKey,
        sessionId: String,
        grantedScopes: Set<String>,
        callback: ConnectionAuthorizationCallback = ConnectionAuthorizationCallback(),
    ): BrokerCall<ConnectionAuthorizationCompletion> = callWithProject { project ->
        if (!sessionId.isValidConnectionPart() || grantedScopes.any { !it.isValidScope() }) {
            return@callWithProject BrokerCall.Failure("invalid_authorization_session", false)
        }
        when (val result = api.connectionCompleteAuthorization(
            project, key.provider, key.connectionId, sessionId, grantedScopes, callback,
        )) {
            is BrokerCall.Failure -> result
            is BrokerCall.Success -> BrokerCall.Success(ConnectionAuthorizationCompletion(result.value))
        }
    }

    suspend fun status(key: ConnectionKey): BrokerCall<BrokerConnectionSnapshot> =
        callWithProject { project -> api.connectionStatus(project, key.provider, key.connectionId) }

    suspend fun health(key: ConnectionKey, force: Boolean = false): BrokerCall<BrokerConnectionSnapshot> =
        callWithProject { project -> api.connectionHealth(project, key.provider, key.connectionId, force) }

    suspend fun refresh(
        key: ConnectionKey,
        force: Boolean = false,
        credential: String? = null,
    ): BrokerCall<BrokerRefreshResult> = callWithProject { project ->
        api.connectionRefresh(project, key.provider, key.connectionId, force, credential)
    }

    suspend fun accessToken(
        key: ConnectionKey,
        requiredScopes: Set<String>,
        operationId: String = UUID.randomUUID().toString(),
        credential: String? = null,
    ): BrokerCall<BrokerSealedResult> = callWithProject { project ->
        val publicKey = devicePublicKey()?.takeIf(String::isNotBlank)
            ?: return@callWithProject BrokerCall.Failure("device_key_unavailable", false)
        if (requiredScopes.any { !it.isValidScope() }) {
            return@callWithProject BrokerCall.Failure("invalid_scope_request", false)
        }
        api.connectionAccessToken(
            project, key.provider, key.connectionId, operationId, publicKey, requiredScopes, credential,
        )
    }

    suspend fun list(
        provider: String? = null,
        connectionId: String? = null,
    ): BrokerCall<List<BrokerConnectionSnapshot>> = callWithProject { project ->
        if (provider != null && !provider.isValidConnectionPart()) {
            return@callWithProject BrokerCall.Failure("invalid_connection_key", false)
        }
        if (connectionId != null && !connectionId.isValidConnectionPart()) {
            return@callWithProject BrokerCall.Failure("invalid_connection_key", false)
        }
        api.connectionList(project, provider, connectionId)
    }

    suspend fun revoke(key: ConnectionKey): BrokerCall<ConnectionMutationResult> =
        callWithProject { project -> api.connectionRevoke(project, key.provider, key.connectionId) }

    private suspend fun <T> callWithProject(
        block: suspend (serverProjectId: String) -> BrokerCall<T>,
    ): BrokerCall<T> {
        val project = projectIdProvider.currentServerProjectId()?.trim()
            ?.takeIf { it.isValidConnectionPart() }
            ?: return BrokerCall.Failure("server_project_required", false)
        return runCatching { block(project) }.getOrElse {
            BrokerCall.Failure("network_error", true, ambiguous = true)
        }
    }
}

enum class ConnectionStorageMode(val wireValue: String) {
    DEVICE_HPKE("DEVICE_HPKE"),
    SERVER_VAULT("SERVER_VAULT"),
}

data class ConnectionSharingPolicy(
    val roles: Set<String>,
    val scopes: Set<String>,
)

data class ConnectionAuthorizationCallback(
    val credential: String? = null,
    val authorizationCode: String? = null,
    val redirectUri: String? = null,
    val providerSubject: String? = null,
    val providerTenant: String? = null,
    val providerResourceId: String? = null,
)

private fun String.isValidConnectionPart(): Boolean =
    length in 1..128 && matches(Regex("^[A-Za-z0-9._~-]+$"))

private fun String.isValidScope(): Boolean =
    length in 1..128 && !containsAnyWhitespace() && !contains('"')

private fun String.containsAnyWhitespace(): Boolean = any(Char::isWhitespace)
