package com.airi.assistant.connector.oauth.broker

import com.airi.assistant.connector.oauth.engine.RedirectRequirement

/**
 * A provider that needs the AIRI Broker (strategy D: its token exchange requires a client
 * secret). Everything provider-shaped is data. Endpoints on the SERVER side live in
 * functions/broker/providers.js; this client side only needs the authorize page and policy flags.
 *
 * Box's authorize URL and read scope were checked against official Box pages on 2026-12-02.
 * Asana and Todoist remain unverified in this pass. Documentation review is not live credential
 * or device verification; no provider may be enabled on this metadata alone.
 */
data class BrokerProviderSpec(
    val connectorId: String,
    val providerName: String,
    val authorizeUrl: String,
    val scopeParameter: String = "scope",
    val scopeSeparator: String = " ",
    val extraAuthorizeParams: Map<String, String> = emptyMap(),
    /** Send a PKCE challenge and verifier (only where the provider documents PKCE). */
    val pkce: Boolean = false,
    /** Rotating refresh tokens are single-use: a lost response can strand the connection. */
    val rotatesRefreshToken: Boolean = true,
    val noRefresh: Boolean = false,
    val redirect: RedirectRequirement = RedirectRequirement.HTTPS_APP_LINK,
    val defaultReadScopes: Set<String> = emptySet(),
    /** Provider's documented reuse window for a refresh token already spent (informational). */
    val refreshGraceSeconds: Int = 0,
)

object BrokerProviderSpecs {
    val box = BrokerProviderSpec(
        connectorId = "box", providerName = "Box",
        authorizeUrl = "https://account.box.com/api/oauth2/authorize",
        defaultReadScopes = setOf("root_readonly"),
    )
    val asana = BrokerProviderSpec(
        connectorId = "asana", providerName = "Asana",
        authorizeUrl = "https://app.asana.com/-/oauth_authorize",
        pkce = true, rotatesRefreshToken = false,
    )
    val todoist = BrokerProviderSpec(
        connectorId = "todoist", providerName = "Todoist",
        authorizeUrl = "https://todoist.com/oauth/authorize",
        scopeSeparator = ",", defaultReadScopes = setOf("data:read"),
        refreshGraceSeconds = 60,
    )

    /**
     * Activated in the Android client, in rollout order (plan item 23: Box first). Figma is
     * deliberately NOT here: its adapter still sends the personal-token header (X-Figma-Token),
     * which an OAuth token does not use; that change belongs with its adapter work (P4).
     * Jira/Trello/ClickUp/Monday/Canva have no executable adapter yet (COMING_SOON) and so no client spec.
     */
    val all: List<BrokerProviderSpec> = listOf(box, asana, todoist)
    fun get(connectorId: String): BrokerProviderSpec? = all.firstOrNull { it.connectorId == connectorId }
}
