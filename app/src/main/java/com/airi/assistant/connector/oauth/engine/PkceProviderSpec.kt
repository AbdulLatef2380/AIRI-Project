package com.airi.assistant.connector.oauth.engine

import org.json.JSONObject

/**
 * One public-client OAuth provider described as data (strategy A). Adding a provider is a new
 * entry here plus a CI-supplied Client ID; there is no provider-specific control flow.
 */
data class PkceProviderSpec(
    val connectorId: String,
    val providerName: String,
    val authorizeUrl: String,
    val tokenUrl: String,
    /** `scope` for most providers; `user_scope` for Slack user tokens. */
    val scopeParameter: String = "scope",
    val scopeSeparator: String = " ",
    val extraAuthorizeParams: Map<String, String> = emptyMap(),
    /** Redirect forms the provider documents as accepted, in preference order. */
    val redirect: RedirectRequirement,
    /** Slack nests the user token under `authed_user`. */
    val tokenResponseUnwrap: ((JSONObject) -> JSONObject?)? = null,
    /** True only where the provider documents refresh without a client secret for public clients. */
    val refreshWithoutSecret: Boolean = true,
    /**
     * Minimal read scopes requested when the access-profile resolver yields none (these catalog
     * entries are read-only identity/list surfaces). Empty = adapter-defined later (P4).
     */
    val defaultReadScopes: Set<String> = emptySet(),
)

enum class RedirectRequirement {
    /** Documented to accept the custom scheme (Slack PKCE). */
    CUSTOM_SCHEME_OK,
    /** HTTPS only (Airtable, Box) or HTTP/HTTPS only (Linear): needs a verified App Link host. */
    HTTPS_APP_LINK,
    /** Not verified in docs: try App Link first, custom scheme is a device-tested fallback. */
    APP_LINK_PREFERRED,
}

/** Provider table for P2 strategy A. Sources: docs audit 2026-11-29 (see CONNECTOR plan §3). */
object PkceProviderSpecs {
    val dropbox = PkceProviderSpec(
        connectorId = "dropbox",
        providerName = "Dropbox",
        authorizeUrl = "https://www.dropbox.com/oauth2/authorize",
        tokenUrl = "https://api.dropboxapi.com/oauth2/token",
        extraAuthorizeParams = mapOf("token_access_type" to "offline"),
        redirect = RedirectRequirement.APP_LINK_PREFERRED,
        // The PKCE refresh request takes client_id only (Dropbox authorization docs).
    )
    val slack = PkceProviderSpec(
        connectorId = "slack",
        providerName = "Slack",
        authorizeUrl = "https://slack.com/oauth/v2/authorize",
        tokenUrl = "https://slack.com/api/oauth.v2.access",
        scopeParameter = "user_scope",
        scopeSeparator = ",",
        defaultReadScopes = setOf("channels:read", "users:read"),
        redirect = RedirectRequirement.CUSTOM_SCHEME_OK,
        tokenResponseUnwrap = { it.optJSONObject("authed_user") },
    )
    val gitlab = PkceProviderSpec(
        connectorId = "gitlab",
        providerName = "GitLab",
        authorizeUrl = "https://gitlab.com/oauth/authorize",
        tokenUrl = "https://gitlab.com/oauth/token",
        defaultReadScopes = setOf("read_api", "read_user"),
        redirect = RedirectRequirement.APP_LINK_PREFERRED,
    )
    val airtable = PkceProviderSpec(
        connectorId = "airtable",
        providerName = "Airtable",
        authorizeUrl = "https://airtable.com/oauth2/v1/authorize",
        tokenUrl = "https://airtable.com/oauth2/v1/token",
        // schema.bases:read lists bases (the P4 adapter's read); record scopes need a base id and come with later actions.
        defaultReadScopes = setOf("schema.bases:read"),
        redirect = RedirectRequirement.HTTPS_APP_LINK,
    )
    val zoom = PkceProviderSpec(
        connectorId = "zoom",
        providerName = "Zoom",
        authorizeUrl = "https://zoom.us/oauth/authorize",
        tokenUrl = "https://zoom.us/oauth/token",
        // Loopback/custom-scheme acceptance is UNVERIFIED in the audit: App Link first.
        redirect = RedirectRequirement.APP_LINK_PREFERRED,
    )

    /** Needs "Public Client" enabled in the Discord Developer Portal to refresh without a secret. */
    val discord = PkceProviderSpec(
        connectorId = "discord",
        providerName = "Discord",
        authorizeUrl = "https://discord.com/oauth2/authorize",
        tokenUrl = "https://discord.com/api/oauth2/token",
        defaultReadScopes = setOf("identify", "guilds"),
        redirect = RedirectRequirement.APP_LINK_PREFERRED,
    )

    val all: List<PkceProviderSpec> = listOf(dropbox, slack, gitlab, airtable, zoom, discord)
    fun get(connectorId: String): PkceProviderSpec? = all.firstOrNull { it.connectorId == connectorId }
}
