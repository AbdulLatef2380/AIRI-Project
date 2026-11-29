package com.airi.assistant.connector.oauth.engine

import com.airi.assistant.auth.SecureStorage

/**
 * [OAuthTokenVault] over [SecureStorage] (AES-256-GCM). If encrypted storage is unavailable
 * writes fail closed (return false) and nothing is persisted in plaintext.
 */
class SecureStorageOAuthTokenVault(
    private val storage: () -> SecureStorage?,
) : OAuthTokenVault {
    override fun read(connectionKey: String): OAuthTokenSet? =
        runCatching { storage()?.getBrokerSecret(name(connectionKey))?.let(OAuthTokenSet::fromJson) }.getOrNull()

    override fun write(connectionKey: String, tokens: OAuthTokenSet): Boolean =
        runCatching { storage()?.saveBrokerSecret(name(connectionKey), tokens.toJson()) ?: false }.getOrDefault(false)

    override fun clear(connectionKey: String) {
        runCatching { storage()?.clearBrokerSecret(name(connectionKey)) }
    }

    private fun name(connectionKey: String) = "oauth_tokens_v1:" + connectionKey.filter { it.isLetterOrDigit() || it in "_.-" }
}
