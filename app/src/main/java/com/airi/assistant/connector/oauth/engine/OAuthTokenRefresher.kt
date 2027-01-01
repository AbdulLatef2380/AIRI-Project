package com.airi.assistant.connector.oauth.engine

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Public-client refresh (no client secret). Confidential providers go through the Broker (strategy D). */
data class PublicClientRefreshConfig(val clientId: String, val tokenUrl: String)

sealed interface AccessTokenResult {
    /** [accessToken] is secret: callers must not log it. */
    class Ready(val accessToken: String, val grantedScopes: Set<String>) : AccessTokenResult {
        override fun toString() = "Ready(accessToken=<redacted>, grantedScopes=$grantedScopes)"
    }
    /** Refresh is impossible or was rejected for good: surface NEEDS_REAUTH with a reconnect action. */
    data object NeedsReauth : AccessTokenResult
    /** Nothing was changed; the stored refresh token is intact, retry later. */
    data class Transient(val httpStatus: Int? = null) : AccessTokenResult
    /** New tokens could not be persisted. Treated as NEEDS_REAUTH-class: a rotated token may be lost. */
    data object StorageFailed : AccessTokenResult
}

/**
 * Atomic refresh: one in-flight refresh per connection (mutex), and a rotated token is persisted
 * BEFORE the new access token is handed out, so a crash after the provider rotated cannot lose it
 * silently. A waiter that arrives after a refresh finished re-reads the vault and reuses the
 * result instead of spending the (single-use) refresh token a second time.
 */
class OAuthTokenRefresher(
    private val vault: OAuthTokenVault,
    private val transport: OAuthHttpTransport,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun validAccessToken(connectionKey: String, config: PublicClientRefreshConfig): AccessTokenResult =
        locks.getOrPut(connectionKey) { Mutex() }.withLock {
            val now = clock()
            val current = vault.read(connectionKey) ?: return@withLock AccessTokenResult.NeedsReauth
            if (current.isAccessValid(now)) {
                return@withLock AccessTokenResult.Ready(current.accessToken, current.grantedScopes)
            }
            if (!current.canRefresh(now)) return@withLock AccessTokenResult.NeedsReauth

            val response = try {
                transport.postForm(
                    config.tokenUrl,
                    mapOf(
                        "client_id" to config.clientId,
                        "grant_type" to "refresh_token",
                        "refresh_token" to current.refreshToken!!,
                    ),
                )
            } catch (_: IOException) {
                return@withLock AccessTokenResult.Transient()
            }
            val json = runCatching { JSONObject(response.body) }.getOrNull()
            val error = json?.optString("error").orEmpty()
            if (error.isNotEmpty()) {
                return@withLock when (error) {
                    in TERMINAL_ERRORS -> AccessTokenResult.NeedsReauth
                    else -> AccessTokenResult.Transient(response.status)
                }
            }
            if (response.status != 200) {
                return@withLock if (response.status == 400 || response.status == 401) AccessTokenResult.NeedsReauth
                else AccessTokenResult.Transient(response.status)
            }
            val refreshed = json?.let { OAuthTokenSet.fromTokenResponse(it, clock(), previous = current) }
                ?: return@withLock AccessTokenResult.Transient(response.status)

            repeat(PERSIST_ATTEMPTS) {
                if (vault.write(connectionKey, refreshed)) {
                    return@withLock AccessTokenResult.Ready(refreshed.accessToken, refreshed.grantedScopes)
                }
            }
            AccessTokenResult.StorageFailed
        }

    private companion object {
        const val PERSIST_ATTEMPTS = 3
        /** Errors that no retry can fix. The last three are Slack's, sent with HTTP 200. */
        val TERMINAL_ERRORS = setOf(
            "invalid_grant", "bad_refresh_token", "invalid_client", "unauthorized_client",
            "invalid_refresh_token", "token_revoked", "account_inactive",
        )
        /** Process-wide: two refresher instances must still never refresh one connection concurrently. */
        val locks = ConcurrentHashMap<String, Mutex>()
    }
}
