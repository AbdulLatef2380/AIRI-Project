package com.airi.assistant.connector

/**
 * Compatibility projection of the canonical Functions provider contract.
 * Android does not enable a provider from this projection and never stores
 * token material here; the server registry remains authoritative.
 */
data class ProviderAdapterContract(
    val catalogId: String,
    val provider: String,
    val authMode: ConnectorAuthMode,
    val requiredScopes: List<String>,
    val healthEndpoint: String,
    val adapterId: String,
    val officialDocsUrl: String,
    val readOnlyFirst: Boolean = true,
    val contractVersion: Int = 1,
    val adapterVersion: Int = 1,
    val refreshEndpoint: String? = null,
    val revocationEndpoint: String? = null,
    val clientAuthentication: String = "PROVIDER_SPECIFIC",
    val pkcePolicy: String = "UNVERIFIED",
    val evidenceStatus: String = "UNVERIFIED",
    val enabledInRelease: Boolean = false,
    val errorMapVersion: Int = 1,
) {
    /** A projection cannot prove server/device evidence or provider health. */
    val isExecutable: Boolean = false
}

/**
 * Batch contract only. This object describes what an adapter must implement;
 * it intentionally does not execute HTTP, OAuth, or provider logic.
 */
object RemainingProviderAdapterContracts {
    val all: List<ProviderAdapterContract> = listOf(
        ProviderAdapterContract("google_meet", "Google", ConnectorAuthMode.OAUTH2_PKCE, listOf("https://www.googleapis.com/auth/meetings.space.created"), "https://meet.googleapis.com/v2/spaces", "google_workspace", "https://developers.google.com/meet/api"),
        ProviderAdapterContract("bitbucket", "Bitbucket", ConnectorAuthMode.OAUTH2_CONFIDENTIAL, listOf("repository"), "https://api.bitbucket.org/2.0/user", "bitbucket", "https://developer.atlassian.com/cloud/bitbucket/rest/"),
        ProviderAdapterContract("microsoft_onedrive", "Microsoft", ConnectorAuthMode.OAUTH2_PKCE, listOf("Files.Read", "offline_access"), "https://graph.microsoft.com/v1.0/me/drive", "microsoft_graph", "https://learn.microsoft.com/en-us/graph/api/driveitem-list-children"),
        ProviderAdapterContract("microsoft_teams", "Microsoft", ConnectorAuthMode.OAUTH2_PKCE, listOf("Team.ReadBasic.All", "offline_access"), "https://graph.microsoft.com/v1.0/me/joinedTeams", "microsoft_graph", "https://learn.microsoft.com/en-us/graph/api/user-list-joinedteams"),
        ProviderAdapterContract("microsoft_sharepoint", "Microsoft", ConnectorAuthMode.OAUTH2_PKCE, listOf(ConnectorProviderScopes.MICROSOFT_USER_READ, ConnectorProviderScopes.MICROSOFT_SITES_READ), "https://graph.microsoft.com/v1.0/sites/root", "microsoft_graph", "https://learn.microsoft.com/en-us/graph/api/resources/sharepoint"),
        ProviderAdapterContract("jira", "Atlassian", ConnectorAuthMode.OAUTH2_CONFIDENTIAL, listOf("read:jira-work", "offline_access"), "https://api.atlassian.com/me", "atlassian", "https://developer.atlassian.com/cloud/jira/platform/rest/v3/"),
        ProviderAdapterContract("trello", "Trello", ConnectorAuthMode.OAUTH2_CONFIDENTIAL, listOf("read"), "https://api.trello.com/1/members/me", "trello", "https://developer.atlassian.com/cloud/trello/rest/"),
        ProviderAdapterContract("clickup", "ClickUp", ConnectorAuthMode.OAUTH2_CONFIDENTIAL, listOf("read"), "https://api.clickup.com/api/v2/user", "clickup", "https://developer.clickup.com/docs/authentication"),
        ProviderAdapterContract("monday", "Monday.com", ConnectorAuthMode.OAUTH2_CONFIDENTIAL, listOf("me:read"), "https://api.monday.com/v2", "monday", "https://developer.monday.com/api-reference/docs/authentication"),
        ProviderAdapterContract("dropbox", "Dropbox", ConnectorAuthMode.OAUTH2_PKCE, listOf(ConnectorProviderScopes.DROPBOX_ACCOUNT_INFO_READ, ConnectorProviderScopes.DROPBOX_FILES_METADATA_READ), "https://api.dropboxapi.com/2/users/get_current_account", "dropbox", "https://docs.dropboxapi.com/dropbox-api/docs/oauth"),
        ProviderAdapterContract("box", "Box", ConnectorAuthMode.OAUTH2_CONFIDENTIAL, listOf(ConnectorProviderScopes.BOX_ROOT_READONLY), "https://api.box.com/2.0/users/me", "box", "https://developer.box.com/guides/authentication/oauth2"),
        ProviderAdapterContract("canva", "Canva", ConnectorAuthMode.OAUTH2_CONFIDENTIAL, listOf("asset:read", "design:content:read"), "https://api.canva.com/rest/v1/user", "canva", "https://www.canva.dev/docs/connect/"),
        ProviderAdapterContract("airtable", "Airtable", ConnectorAuthMode.OAUTH2_PKCE, listOf("data.records:read"), "https://api.airtable.com/v0/meta/whoami", "airtable", "https://airtable.com/developers/web/api/oauth-reference"),
        ProviderAdapterContract("zoom", "Zoom", ConnectorAuthMode.OAUTH2_PKCE, listOf("user:read"), "https://api.zoom.us/v2/users/me", "zoom", "https://developers.zoom.us/docs/integrations/oauth/"),
        ProviderAdapterContract("whatsapp_business", "Meta", ConnectorAuthMode.OAUTH2_CONFIDENTIAL, listOf("whatsapp_business_management", "whatsapp_business_messaging"), "https://graph.facebook.com/v21.0/me", "whatsapp_business", "https://developers.facebook.com/docs/whatsapp/cloud-api"),
    )

    private val byId = all.associateBy { it.catalogId }

    fun get(catalogId: String): ProviderAdapterContract? = byId[catalogId]
}
