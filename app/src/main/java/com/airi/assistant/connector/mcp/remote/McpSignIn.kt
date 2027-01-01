package com.airi.assistant.connector.mcp.remote

import com.airi.assistant.connector.oauth.OAuthStateRegistry
import com.airi.assistant.connector.oauth.engine.OAuthRedirectResolver

/** Browser round trip: [begin] builds the provider page URL, [complete] redeems the callback. */
class McpSignIn(
    private val oauth: McpOAuthClient,
    private val appLinkHost: String,
    /** Hosted client ID metadata document; blank keeps dynamic registration. */
    private val clientMetadataUrl: String = "",
    /** Pre-registered public Client IDs keyed by connector id; blank or absent means none. */
    private val preRegisteredClientIds: Map<String, String> = emptyMap(),
) {
    /**
     * The verified App Link is preferred. The custom scheme is the fallback for builds without a
     * domain and for servers that accept it; PKCE protects the code if another app claims the scheme.
     */
    fun redirectCandidates(): List<String> {
        val host = appLinkHost.trim().lowercase().takeIf(OAuthRedirectResolver::isPlainHost)
        return listOfNotNull(
            host?.let { "https://$it${OAuthRedirectResolver.APP_LINK_PATH}" },
            OAuthRedirectResolver.CUSTOM_SCHEME_REDIRECT,
        )
    }

    suspend fun begin(spec: McpServerSpec, wantsWrite: Boolean): String {
        val metadata = oauth.discover(spec)
        val registration = oauth.register(
            spec, metadata, redirectCandidates(), clientMetadataUrl,
            preRegisteredClientIds[spec.connectorId].orEmpty(),
        )
        val pkce = OAuthStateRegistry.issuePkce(spec.connectorId, ownerBinding = OWNER)
        return oauth.authorizationUrl(metadata, registration, pkce.state, pkce.codeChallenge, wantsWrite)
    }

    /** [pending] comes from a successful, single-use [OAuthStateRegistry.consumeRequest]. */
    suspend fun complete(
        spec: McpServerSpec,
        pending: OAuthStateRegistry.ConsumedRequest,
        code: String,
        callbackIssuer: String?,
    ) {
        val verifier = pending.codeVerifier ?: throw McpAuthException("oauth_verifier_missing")
        oauth.exchange(spec, code, verifier, callbackIssuer)
    }

    companion object {
        /** Marks a pending state as an MCP sign-in. */
        const val OWNER = "remote_mcp"
    }
}
