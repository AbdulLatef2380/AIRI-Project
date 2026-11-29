package com.airi.assistant.connector.oauth

import com.airi.assistant.BuildConfig
import com.airi.assistant.connector.oauth.engine.AccessTokenResult
import com.airi.assistant.connector.oauth.engine.DeviceAuthorization
import com.airi.assistant.connector.oauth.engine.DeviceFlowEngine
import com.airi.assistant.connector.oauth.engine.DeviceFlowFailure
import com.airi.assistant.connector.oauth.engine.DeviceFlowResult
import com.airi.assistant.connector.oauth.engine.OAuthHttpTransport
import com.airi.assistant.connector.oauth.engine.OAuthProviderConfigs
import com.airi.assistant.connector.oauth.engine.OAuthTokenRefresher
import com.airi.assistant.connector.oauth.engine.OAuthTokenVault
import com.airi.assistant.connector.oauth.engine.OkHttpOAuthTransport

/**
 * GitHub App Device Flow service (strategy C): no redirect, no client secret, even for refresh.
 * Service layer only: it is NOT yet wired into begin()/UI (see docs/P2_OAUTH_ENGINE_STATUS.md);
 * the project-scoped Broker session path stays untouched until a device has proven this one.
 */
class GithubDeviceFlowAuthorization(
    private val vault: OAuthTokenVault,
    transport: OAuthHttpTransport = OkHttpOAuthTransport(),
    private val clientId: String = BuildConfig.GITHUB_APP_CLIENT_ID,
) {
    private val engine = DeviceFlowEngine(transport)
    private val refresher = OAuthTokenRefresher(vault, transport)

    val isConfigured: Boolean get() = OAuthProviderConfigs.githubDeviceFlow(clientId) != null

    sealed interface Begin {
        /** Show [userCode] and [verificationUri] (github.com/login/device); then call [awaitConnection]. */
        class CodeReady(val authorization: DeviceAuthorization) : Begin
        data object NotConfigured : Begin
        data class Failed(val reason: DeviceFlowFailure) : Begin
    }

    sealed interface Outcome {
        data object Connected : Outcome
        data class Failed(val reason: DeviceFlowFailure) : Outcome
        data object StorageUnavailable : Outcome
    }

    suspend fun begin(): Begin {
        val config = OAuthProviderConfigs.githubDeviceFlow(clientId) ?: return Begin.NotConfigured
        return when (val r = engine.begin(config)) {
            is DeviceFlowResult.Success -> Begin.CodeReady(r.value)
            is DeviceFlowResult.Failure -> Begin.Failed(r.reason)
        }
    }

    /** Polls until the user approves, then persists the token set encrypted before reporting success. */
    suspend fun awaitConnection(authorization: DeviceAuthorization): Outcome {
        val config = OAuthProviderConfigs.githubDeviceFlow(clientId) ?: return Outcome.Failed(DeviceFlowFailure.INVALID_CLIENT)
        return when (val r = engine.awaitToken(config, authorization)) {
            is DeviceFlowResult.Failure -> Outcome.Failed(r.reason)
            is DeviceFlowResult.Success ->
                if (vault.write(CONNECTION_KEY, r.value)) Outcome.Connected else Outcome.StorageUnavailable
        }
    }

    /** Access token valid now (refreshed atomically when needed), or null => reconnect required. */
    suspend fun freshAccessToken(): String? {
        val config = OAuthProviderConfigs.githubRefresh(clientId) ?: return null
        return (refresher.validAccessToken(CONNECTION_KEY, config) as? AccessTokenResult.Ready)?.accessToken
    }

    fun disconnect() = vault.clear(CONNECTION_KEY)

    companion object { const val CONNECTION_KEY = "github_device" }
}
