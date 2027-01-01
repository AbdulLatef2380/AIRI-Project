package com.airi.assistant.connector.oauth

import com.airi.assistant.BuildConfig
import com.airi.assistant.connector.ConnectorAuthManager
import com.airi.assistant.connector.oauth.engine.AccessTokenResult
import com.airi.assistant.connector.oauth.engine.AuthManagerTokenVault
import com.airi.assistant.connector.oauth.engine.CodeExchangeResult
import com.airi.assistant.connector.oauth.engine.OAuthHttpTransport
import com.airi.assistant.connector.oauth.engine.OAuthRedirectResolver
import com.airi.assistant.connector.oauth.engine.OAuthTokenRefresher
import com.airi.assistant.connector.oauth.engine.OkHttpOAuthTransport
import com.airi.assistant.connector.oauth.engine.PkceAuthorizationUrl
import com.airi.assistant.connector.oauth.engine.PkceCodeExchanger
import com.airi.assistant.connector.oauth.engine.PkceProviderSpec
import com.airi.assistant.connector.oauth.engine.PkceProviderSpecs
import com.airi.assistant.connector.oauth.engine.PublicClientRefreshConfig

/**
 * Provider-independent PKCE orchestration (strategy A). No provider-specific branches: everything
 * provider-shaped lives in [PkceProviderSpecs]. State/verifier handling reuses [OAuthStateRegistry]
 * (one-use, TTL, durable across process death); nothing here logs codes, states, verifiers or tokens.
 */
class GenericPkceAuthorization(
    private val authManager: ConnectorAuthManager,
    private val transport: OAuthHttpTransport = OkHttpOAuthTransport(),
    private val clientIdFor: (String) -> String = { id -> buildConfigClientId(id) },
    private val appLinkHost: String = BuildConfig.OAUTH_APP_LINK_HOST,
    private val allowUnverifiedCustomScheme: Boolean = BuildConfig.DEBUG,
) {
    sealed interface Begin {
        data class Browser(val url: String) : Begin
        /** Client ID or App Link host missing for this build: an AIRI/CI setup gap, not a user step. */
        data class NotConfigured(val reason: String) : Begin
    }

    sealed interface Complete {
        data class Connected(val grantedScopes: Set<String>) : Complete
        data class Failed(val code: String, val retryable: Boolean) : Complete
    }

    private val exchanger = PkceCodeExchanger(transport)
    private val vault = AuthManagerTokenVault(authManager)
    private val refresher = OAuthTokenRefresher(vault, transport)

    fun begin(spec: PkceProviderSpec, scopes: Set<String>): Begin {
        val clientId = clientIdFor(spec.connectorId).trim()
        if (clientId.isEmpty()) return Begin.NotConfigured("client_id_missing")
        val redirect = when (val r = OAuthRedirectResolver.resolve(spec, appLinkHost, allowUnverifiedCustomScheme)) {
            is OAuthRedirectResolver.Resolution.Uri -> r.value
            OAuthRedirectResolver.Resolution.AppLinkHostRequired -> return Begin.NotConfigured("app_link_host_required")
        }
        val effectiveScopes = scopes.ifEmpty { spec.defaultReadScopes }
        val pkce = OAuthStateRegistry.issuePkce(spec.connectorId, requestedScopes = effectiveScopes)
        return Begin.Browser(
            PkceAuthorizationUrl.build(spec, clientId, redirect, pkce.state, pkce.codeChallenge, effectiveScopes),
        )
    }

    /** [pending] comes from a successful, single-use [OAuthStateRegistry.consumeRequest]. */
    suspend fun complete(pending: OAuthStateRegistry.ConsumedRequest, code: String): Complete {
        val spec = PkceProviderSpecs.get(pending.connectorId)
            ?: return Complete.Failed("oauth_provider_unsupported", false)
        val verifier = pending.codeVerifier ?: return Complete.Failed("oauth_verifier_missing", false)
        val clientId = clientIdFor(spec.connectorId).trim().ifEmpty { return Complete.Failed("client_id_missing", false) }
        val redirect = (OAuthRedirectResolver.resolve(spec, appLinkHost, allowUnverifiedCustomScheme)
            as? OAuthRedirectResolver.Resolution.Uri)?.value
            ?: return Complete.Failed("app_link_host_required", false)
        return when (val result = exchanger.exchange(spec, clientId, redirect, code, verifier)) {
            is CodeExchangeResult.Failure -> Complete.Failed(result.code, result.retryable)
            is CodeExchangeResult.Success -> {
                // Persist the PROVIDER-reported grant, not what was requested, for later coverage checks.
                if (!vault.write(spec.connectorId, result.tokens)) Complete.Failed("secure_storage_unavailable", false)
                else {
                    authManager.setExplicitlyDisconnected(spec.connectorId, false)
                    Complete.Connected(result.tokens.grantedScopes)
                }
            }
        }
    }

    /**
     * A usable access token, refreshed first when expired (atomic; one refresh per connection).
     * Null means "reconnect needed" (NEEDS_REAUTH) or a transient failure: the caller must not
     * fabricate a token.
     */
    suspend fun freshAccessToken(connectorId: String): String? {
        val spec = PkceProviderSpecs.get(connectorId) ?: return null
        if (!spec.refreshWithoutSecret) return vault.read(connectorId)?.takeIf { it.isAccessValid(System.currentTimeMillis()) }?.accessToken
        val clientId = clientIdFor(connectorId).trim().ifEmpty { return null }
        val result = refresher.validAccessToken(connectorId, PublicClientRefreshConfig(clientId, spec.tokenUrl))
        return (result as? AccessTokenResult.Ready)?.accessToken
    }

    companion object {
        /**
         * Whether THIS build can actually complete the flow for [spec] (public Client ID present and a
         * redirect the provider accepts). Used by the UI so a Connect button is only offered when it
         * can succeed; verified App Links only, never the debug-only custom-scheme fallback.
         */
        fun isConfiguredForBuild(
            spec: PkceProviderSpec,
            clientIdFor: (String) -> String = { id -> buildConfigClientId(id) },
            appLinkHost: String = BuildConfig.OAUTH_APP_LINK_HOST,
        ): Boolean = clientIdFor(spec.connectorId).isNotBlank() &&
            OAuthRedirectResolver.resolve(spec, appLinkHost, allowUnverifiedCustomScheme = false) is OAuthRedirectResolver.Resolution.Uri

        fun buildConfigClientId(connectorId: String): String = when (connectorId) {
            "slack" -> BuildConfig.SLACK_CLIENT_ID
            "gitlab" -> BuildConfig.GITLAB_CLIENT_ID
            "airtable" -> BuildConfig.AIRTABLE_CLIENT_ID
            "zoom" -> BuildConfig.ZOOM_CLIENT_ID
            "dropbox" -> BuildConfig.DROPBOX_CLIENT_ID
            "discord" -> BuildConfig.DISCORD_CLIENT_ID
            else -> ""
        }
    }
}
