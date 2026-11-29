package com.airi.assistant.connector.app

import com.airi.assistant.connector.ConnectorAuthManager
import com.airi.assistant.connector.oauth.MicrosoftOAuthConfiguration
import com.airi.assistant.connector.oauth.OAuthConfiguration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Owns Microsoft access/refresh token rotation; callers never handle token strings. */
class MicrosoftGraphTokenService(
    private val authManager: ConnectorAuthManager,
    private val configProvider: () -> OAuthConfiguration = MicrosoftOAuthConfiguration::current,
    private val http: OkHttpClient = com.airi.assistant.net.SharedHttp.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    /** Audit 10.8: a single refresh at a time; concurrent callers reuse its result. */
    private val refreshMutex = Mutex()

    private fun currentValidToken(): String? =
        if (authManager.isTokenValid(MicrosoftOAuthConfiguration.CONNECTOR_ID)) {
            authManager.getToken(MicrosoftOAuthConfiguration.CONNECTOR_ID)?.takeIf { it.isNotBlank() }
        } else null

    suspend fun accessToken(forceRefresh: Boolean = false): Result<String> = withContext(Dispatchers.IO) {
        val tokenBefore = authManager.getToken(MicrosoftOAuthConfiguration.CONNECTOR_ID)
        if (!forceRefresh) currentValidToken()?.let { return@withContext Result.success(it) }
        refreshMutex.withLock {
            // Another caller may have refreshed while this one waited for the lock.
            val now = currentValidToken()
            if (now != null && (!forceRefresh || now != tokenBefore)) return@withLock Result.success(now)
            refreshLocked()
        }
    }

    private fun refreshLocked(): Result<String> {
        val id = MicrosoftOAuthConfiguration.CONNECTOR_ID
        val refreshToken = authManager.getRefreshToken(id)
            ?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalStateException("Microsoft authorization is required"))
        val grantedScopes = authManager.getTokenScopes(id)
            .takeIf { it.isNotEmpty() }
            ?: return Result.failure(IllegalStateException("Microsoft authorization scopes are unavailable; reconnect is required"))
        val config = configProvider() as? OAuthConfiguration.Configured
            ?: return Result.failure(IllegalStateException("Microsoft OAuth is not configured"))
        val body = FormBody.Builder()
            .add("client_id", config.clientId)
            .add("scope", grantedScopes.sorted().joinToString(" "))
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .build()
        return runCatching {
            http.newCall(
                Request.Builder()
                    .url("https://login.microsoftonline.com/${config.tenant}/oauth2/v2.0/token")
                    .post(body)
                    .build()
            ).execute().use { response ->
                val json = JSONObject(response.body?.string() ?: "{}")
                val access = json.optString("access_token")
                if (!response.isSuccessful || access.isBlank()) {
                    if (json.optString("error") == "invalid_grant") {
                        // Drop the connection only when the refresh token we used is still the stored
                        // one. If it changed, another path rotated it: keep the connection.
                        if (authManager.getRefreshToken(id) == refreshToken) authManager.revokeToken(id)
                    }
                    error("Microsoft token refresh failed")
                }
                val rotatedRefresh = json.optString("refresh_token").ifBlank { refreshToken }
                val expiresIn = json.optLong("expires_in", 3600L).coerceIn(60L, 86_400L)
                check(authManager.storeToken(
                    id,
                    access,
                    rotatedRefresh,
                    System.currentTimeMillis() + expiresIn * 1000L,
                    grantedScopes,
                )) { "Secure credential storage is unavailable" }
                access
            }
        }.fold(onSuccess = { Result.success(it) }, onFailure = { Result.failure(it) })
    }

    fun clear() {
        authManager.revokeToken(MicrosoftOAuthConfiguration.CONNECTOR_ID)
    }
}
