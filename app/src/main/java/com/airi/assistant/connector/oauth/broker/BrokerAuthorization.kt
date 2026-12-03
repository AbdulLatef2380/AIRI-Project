package com.airi.assistant.connector.oauth.broker

import com.airi.assistant.BuildConfig
import com.airi.assistant.connector.ConnectorAuthManager
import com.airi.assistant.connector.oauth.OAuthStateRegistry
import com.airi.assistant.connector.oauth.engine.AuthManagerTokenVault
import com.airi.assistant.connector.oauth.engine.OAuthRedirectResolver
import java.net.URLEncoder

/**
 * Connect Account for providers that need the Broker (strategy D). Mirrors
 * [com.airi.assistant.connector.oauth.GenericPkceAuthorization]: the user only picks an access
 * level, chooses the account and approves on the provider's official page. The code exchange and
 * every later refresh go through [BrokerTokenService]; no secret exists on the device.
 */
class BrokerAuthorization(
    private val authManager: ConnectorAuthManager,
    private val service: BrokerTokenService,
    private val clientIdFor: (String) -> String = { buildConfigClientId(it) },
    private val appLinkHost: String = BuildConfig.OAUTH_APP_LINK_HOST,
    private val brokerBaseUrl: String = BuildConfig.BROKER_BASE_URL,
) {
    sealed interface Begin {
        data class Browser(val url: String) : Begin
        data class NotConfigured(val reason: String) : Begin
    }

    sealed interface Complete {
        data class Connected(val grantedScopes: Set<String>) : Complete
        data class Failed(val code: String, val retryable: Boolean) : Complete
    }

    private val vault = AuthManagerTokenVault(authManager)

    fun begin(spec: BrokerProviderSpec, scopes: Set<String>): Begin {
        if (!isBrokerConfigured(brokerBaseUrl)) return Begin.NotConfigured("broker_url_missing")
        val clientId = clientIdFor(spec.connectorId).trim()
        if (clientId.isEmpty()) return Begin.NotConfigured("client_id_missing")
        val redirect = redirectFor(spec) ?: return Begin.NotConfigured("app_link_host_required")
        val effective = scopes.ifEmpty { spec.defaultReadScopes }
        val params = linkedMapOf("response_type" to "code", "client_id" to clientId, "redirect_uri" to redirect)
        if (spec.pkce) {
            val pkce = OAuthStateRegistry.issuePkce(spec.connectorId, requestedScopes = effective)
            params["state"] = pkce.state
            params["code_challenge"] = pkce.codeChallenge
            params["code_challenge_method"] = "S256"
        } else {
            params["state"] = OAuthStateRegistry.issueWithScopes(spec.connectorId, effective)
        }
        if (effective.isNotEmpty()) params[spec.scopeParameter] = effective.sorted().joinToString(spec.scopeSeparator)
        params.putAll(spec.extraAuthorizeParams)
        return Begin.Browser(buildUrl(spec.authorizeUrl, params))
    }

    /** [pending] comes from a successful, single-use [OAuthStateRegistry.consumeRequest]. */
    suspend fun complete(pending: OAuthStateRegistry.ConsumedRequest, code: String): Complete {
        val spec = BrokerProviderSpecs.get(pending.connectorId) ?: return Complete.Failed("oauth_provider_unsupported", false)
        val redirect = redirectFor(spec) ?: return Complete.Failed("app_link_host_required", false)
        if (spec.pkce && pending.codeVerifier == null) return Complete.Failed("oauth_verifier_missing", false)
        return when (val out = service.exchange(spec, spec.connectorId, code, pending.codeVerifier.takeIf { spec.pkce }, redirect)) {
            is BrokerOutcome.Ready -> {
                authManager.setExplicitlyDisconnected(spec.connectorId, false)
                Complete.Connected(out.grantedScopes)
            }
            BrokerOutcome.StorageFailed -> Complete.Failed("secure_storage_unavailable", false)
            BrokerOutcome.NeedsReauth -> Complete.Failed("token_exchange_rejected", false)
            is BrokerOutcome.Rejected -> Complete.Failed("token_exchange_rejected", false)
            is BrokerOutcome.Unavailable -> Complete.Failed("broker_unavailable", false)
            is BrokerOutcome.Transient -> Complete.Failed("broker_unavailable", true)
        }
    }

    /** A usable access token (refreshed through the Broker when expired) or null: reconnect/transient. */
    suspend fun freshAccessToken(connectorId: String): String? {
        val spec = BrokerProviderSpecs.get(connectorId) ?: return null
        return (service.validAccessToken(spec, connectorId) as? BrokerOutcome.Ready)?.accessToken
    }

    /** Distinguishes "reconnect needed" from a transient failure for the UI state (NEEDS_REAUTH). */
    suspend fun accessState(connectorId: String): BrokerOutcome? =
        BrokerProviderSpecs.get(connectorId)?.let { service.validAccessToken(it, connectorId) }

    /** Re-drives an exchange that was interrupted by a kill or a lost response (same operationId). */
    suspend fun resumePending(connectorId: String): BrokerOutcome? =
        BrokerProviderSpecs.get(connectorId)?.let { service.resumeExchange(it, connectorId) }

    suspend fun revoke(connectorId: String) {
        BrokerProviderSpecs.get(connectorId)?.let { service.revoke(it, connectorId) }
    }

    private fun redirectFor(spec: BrokerProviderSpec): String? =
        (OAuthRedirectResolver.resolve(spec.redirect, appLinkHost, allowUnverifiedCustomScheme = false)
            as? OAuthRedirectResolver.Resolution.Uri)?.value

    companion object {
        /** Production wiring: callable Broker + Firebase Auth/App Check + Tink HPKE + encrypted pending store. */
        fun createDefault(
            authManager: ConnectorAuthManager,
            secureStorage: () -> com.airi.assistant.auth.SecureStorage?,
            serverProjectId: () -> String? = { null },
        ): BrokerAuthorization {
            val credentials = FirebaseBrokerCredentials()
            val service = BrokerTokenService(
                api = CallableBrokerApi(BuildConfig.BROKER_BASE_URL, credentials),
                keys = TinkBrokerDeviceKeyFactory(),
                pending = SecureStorageBrokerPendingStore(secureStorage),
                vault = AuthManagerTokenVault(authManager),
                uid = { credentials.uid() },
                serverProjectId = serverProjectId,
            )
            return BrokerAuthorization(authManager, service)
        }

        fun isBrokerConfigured(baseUrl: String = BuildConfig.BROKER_BASE_URL): Boolean =
            baseUrl.trim().startsWith("https://") && baseUrl.trim().length > "https://".length

        /** Whether THIS build can complete the flow: Broker URL, public Client ID and a verified App Link host. */
        fun isConfiguredForBuild(
            spec: BrokerProviderSpec,
            clientIdFor: (String) -> String = { buildConfigClientId(it) },
            appLinkHost: String = BuildConfig.OAUTH_APP_LINK_HOST,
            brokerBaseUrl: String = BuildConfig.BROKER_BASE_URL,
        ): Boolean = isBrokerConfigured(brokerBaseUrl) && clientIdFor(spec.connectorId).isNotBlank() &&
            OAuthRedirectResolver.resolve(spec.redirect, appLinkHost, allowUnverifiedCustomScheme = false) is OAuthRedirectResolver.Resolution.Uri

        fun buildConfigClientId(connectorId: String): String = when (connectorId) {
            "box" -> BuildConfig.BOX_CLIENT_ID
            "asana" -> BuildConfig.ASANA_CLIENT_ID
            "todoist" -> BuildConfig.TODOIST_CLIENT_ID
            else -> ""
        }

        internal fun buildUrl(base: String, params: Map<String, String>): String {
            val query = params.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
            return base + (if ('?' in base) "&" else "?") + query
        }

        private fun enc(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
    }
}
