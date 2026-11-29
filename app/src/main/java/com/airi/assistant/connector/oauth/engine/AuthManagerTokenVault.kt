package com.airi.assistant.connector.oauth.engine

import com.airi.assistant.connector.ConnectorAuthManager

/**
 * Adapts the existing encrypted [ConnectorAuthManager] token slots to [OAuthTokenVault], so the
 * generic engine reuses the storage the connectors already read. [OAuthTokenVault.write] is true
 * only when the encrypted commit succeeded. The pasted-credential slot "token" is mirrored
 * best-effort so legacy readers keep working; the access slot stays the source of truth.
 */
class AuthManagerTokenVault(private val authManager: ConnectorAuthManager) : OAuthTokenVault {
    override fun read(connectionKey: String): OAuthTokenSet? {
        val access = authManager.getToken(connectionKey)?.takeIf { it.isNotBlank() } ?: return null
        return OAuthTokenSet(
            accessToken = access,
            refreshToken = authManager.getRefreshToken(connectionKey)?.takeIf { it.isNotBlank() },
            expiresAtMs = authManager.getTokenExpiryMs(connectionKey),
            grantedScopes = authManager.getTokenScopes(connectionKey),
        )
    }

    override fun write(connectionKey: String, tokens: OAuthTokenSet): Boolean {
        val committed = authManager.storeToken(
            connectorId = connectionKey,
            accessToken = tokens.accessToken,
            refreshToken = tokens.refreshToken,
            expiresAtMs = tokens.expiresAtMs,
            scopes = tokens.grantedScopes,
        )
        if (committed) authManager.storeCredential(connectionKey, "token", tokens.accessToken)
        return committed
    }

    override fun clear(connectionKey: String) {
        authManager.revokeToken(connectionKey)
        authManager.clearCredential(connectionKey, "token")
    }
}
