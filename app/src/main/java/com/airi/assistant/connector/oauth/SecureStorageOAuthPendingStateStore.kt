package com.airi.assistant.connector.oauth

import com.airi.assistant.auth.SecureStorage

/**
 * [OAuthPendingStateStore] backed by [SecureStorage] (AES-256-GCM
 * EncryptedSharedPreferences). When the keystore is unavailable SecureStorage
 * refuses broker-secret writes, so nothing is ever written in plaintext and the
 * registry silently degrades to in-memory behaviour.
 *
 * [storage] is resolved lazily so installing the store at process start does not
 * force Keystore initialisation on the main thread before it is needed.
 */
class SecureStorageOAuthPendingStateStore(
    private val storage: () -> SecureStorage?,
) : OAuthPendingStateStore {

    override fun read(): String? = runCatching { storage()?.getBrokerSecret(KEY) }.getOrNull()

    override fun write(blob: String): Boolean =
        runCatching { storage()?.saveBrokerSecret(KEY, blob) ?: false }.getOrDefault(false)

    override fun clear() {
        runCatching { storage()?.clearBrokerSecret(KEY) }
    }

    private companion object {
        const val KEY = "oauth_pending_state_v1"
    }
}
