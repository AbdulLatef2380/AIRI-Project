package com.airi.assistant.connector

/** Delivery waves for the remaining connector catalog. */
enum class ConnectorRolloutBatch {
    LIVE_ADAPTERS,
    MICROSOFT,
    COMMUNICATION,
    FILES,
    PRODUCTIVITY,
    DEVELOPMENT,
    AUTOMATION,
    DESIGN_AND_MEETINGS,
}

enum class ConnectorAdapterReadiness {
    LIVE,
    CATALOG_ONLY,
    CONFIGURATION_REQUIRED,
}

data class ConnectorRolloutEntry(
    val connectorId: String,
    val provider: String,
    val batch: ConnectorRolloutBatch,
    val authMode: ConnectorAuthMode,
    val requiredAdapter: String,
    val readiness: ConnectorAdapterReadiness,
    val officialDocsUrl: String?,
) {
    val canStartAuthorization: Boolean
        get() = readiness == ConnectorAdapterReadiness.LIVE

    val blockedReason: String?
        get() = when (readiness) {
            ConnectorAdapterReadiness.LIVE -> null
            ConnectorAdapterReadiness.CATALOG_ONLY ->
                "The official AIRI runtime adapter for $provider is not installed yet."
            ConnectorAdapterReadiness.CONFIGURATION_REQUIRED ->
                "The $provider adapter is installed but provider configuration is required."
        }
}

/**
 * Single source of truth for rollout ownership. It is intentionally derived
 * from the catalog so a new catalog item cannot silently skip a delivery wave.
 */
object ConnectorRolloutRegistry {
    /** Catalog surfaces with a registered executable adapter. Do not infer this
     * from a shared runtime id: google and microsoft_graph each serve both
     * implemented and catalog-only surfaces. */
    private val liveCatalogIds = setOf(
        "google_gmail", "google_calendar", "google_drive", "google_docs", "google_sheets", "google_contacts", "google_tasks",
        "microsoft_outlook", "microsoft_calendar", "microsoft_onedrive", "microsoft_teams", "microsoft_sharepoint", "microsoft_todo",
        "github", "telegram", "notion", "gitlab", "linear", "slack", "discord", "asana", "todoist", "figma", "dropbox",
        "airtable", "zoom",
        "google_meet", "google_slides", "google_forms", "google_youtube", "google_analytics", "google_search_console", "google_classroom", "miro", "jira", "monday", "sentry", "cloudflare", "supabase", "neon", "intercom", "webflow", "paypal", "stripe", "wix", "posthog",
    )

    /** Non-catalog runtimes are evaluated independently from catalog readiness. */
    private val liveRuntimeIds = setOf(
        "remote_llm", "android_intent", "voice_mtmd", "clipboard", "device_apps", "contacts", "system_info",
    )

    private val microsoft = setOf(
        "microsoft_outlook", "microsoft_calendar", "microsoft_onedrive",
        "microsoft_teams", "microsoft_sharepoint", "microsoft_todo",
    )
    private val communication = setOf("slack", "discord")
    private val files = setOf("dropbox", "box")
    private val productivity = setOf("trello", "asana", "clickup", "monday", "todoist")
    private val development = setOf("bitbucket", "gitlab", "jira", "linear")
    private val automation = setOf("airtable")
    private val designAndMeetings = setOf("figma", "canva", "zoom", "google_docs", "google_sheets", "google_contacts", "google_tasks", "google_meet")

    fun forDefinition(definition: ConnectorDefinition): ConnectorRolloutEntry {
        val id = definition.id
        val runtimeId = definition.runtimeConnectorId()
        val batch = when (id) {
            in microsoft -> ConnectorRolloutBatch.MICROSOFT
            in communication -> ConnectorRolloutBatch.COMMUNICATION
            in files -> ConnectorRolloutBatch.FILES
            in productivity -> ConnectorRolloutBatch.PRODUCTIVITY
            in development -> ConnectorRolloutBatch.DEVELOPMENT
            in automation -> ConnectorRolloutBatch.AUTOMATION
            in designAndMeetings -> ConnectorRolloutBatch.DESIGN_AND_MEETINGS
            else -> ConnectorRolloutBatch.LIVE_ADAPTERS
        }
        val mode = ConnectorAuthStrategies.forMeta(definition.toConnectorMeta()).mode
        val readiness = when {
            id in liveCatalogIds -> ConnectorAdapterReadiness.LIVE
            id !in OfficialConnectorCatalog.all.map { it.id } && runtimeId in liveRuntimeIds -> ConnectorAdapterReadiness.LIVE
            definition.status == ConnectorAvailability.PARTIAL -> ConnectorAdapterReadiness.CONFIGURATION_REQUIRED
            else -> ConnectorAdapterReadiness.CATALOG_ONLY
        }
        return ConnectorRolloutEntry(
            connectorId = id,
            provider = definition.provider,
            batch = batch,
            authMode = mode,
            requiredAdapter = if (id == "zapier") {
                "ServerSideZapierOAuthBroker"
            } else if (com.airi.assistant.connector.mcp.remote.McpServerSpecs.get(runtimeId) != null) {
                "RemoteMcpConnector"
            } else if (id in setOf("gitlab", "slack", "discord", "asana", "todoist", "figma", "airtable", "zoom")) {
                "ProviderTokenConnector"
            } else if (id == "dropbox") {
                "DropboxConnector"
            } else if (id == "box") {
                "BoxConnector"
            } else {
                "${definition.provider.replace(" ", "")}${definition.name.replace(" ", "")}Connector"
            },
            readiness = readiness,
            officialDocsUrl = definition.documentationUrl ?: definition.website,
        )
    }

    fun all(): List<ConnectorRolloutEntry> = OfficialConnectorCatalog.all.map(::forDefinition)

    /**
     * Google is a shared runtime identity rather than another provider surface.
     * Keep an aggregate entry for readiness callers, but do not make it
     * authorizable: consent is always requested through one catalog surface.
     */
    fun get(id: String): ConnectorRolloutEntry? = when (id) {
        "google" -> ConnectorRolloutEntry(
            connectorId = "google",
            provider = "Google",
            batch = ConnectorRolloutBatch.LIVE_ADAPTERS,
            authMode = ConnectorAuthMode.OAUTH2_PKCE,
            requiredAdapter = "GoogleConnector",
            readiness = ConnectorAdapterReadiness.CONFIGURATION_REQUIRED,
            officialDocsUrl = "https://developers.google.com/identity/sign-in/android/authorize-access",
        )
        else -> OfficialConnectorCatalog.get(id)?.let(::forDefinition)
    }

    /**
     * UI gate: whether a user-started authorization for [id] can proceed.
     * The shared Google identity card is always startable because it is routed
     * to a concrete Google surface. Ids without a rollout entry (local/system
     * runtimes) are not blocked here; [ConnectorAuthorizationManager.begin]
     * still validates them.
     */
    fun isAuthorizationAvailable(id: String, debugBuild: Boolean = com.airi.assistant.BuildConfig.DEBUG): Boolean = when {
        id == "google" -> true
        // P5-27: restricted Google scopes (Gmail, Drive metadata) are "pending Google review" in release.
        id in com.airi.assistant.integrations.google.GoogleDataScopes.surfaceIds ->
            GoogleScopeReleasePolicy.surfaceEnabled(id, debugBuild) && (get(id)?.canStartAuthorization ?: true)
        // Pasted-credential connectors are not offered to normal users (P0 item 6).
        // ...unless the connector now has a public-client OAuth path that THIS build can complete.
        !ManualCredentialEntryPolicy.userEntryAllowed(id, debugBuild) ->
            // Hosted MCP sign-in needs no build configuration.
            com.airi.assistant.connector.mcp.remote.McpServerSpecs.get(ConnectorRuntimeDescriptors.runtimeIdFor(id)) != null ||
            (com.airi.assistant.connector.oauth.engine.PkceProviderSpecs.get(id)
                ?.let { com.airi.assistant.connector.oauth.GenericPkceAuthorization.isConfiguredForBuild(it) } == true) ||
                (com.airi.assistant.connector.oauth.broker.BrokerProviderSpecs.get(id)
                    ?.let { com.airi.assistant.connector.oauth.broker.BrokerAuthorization.isConfiguredForBuild(it) } == true)
        else -> get(id)?.canStartAuthorization ?: true
    }

    fun forBatch(batch: ConnectorRolloutBatch): List<ConnectorRolloutEntry> =
        all().filter { it.batch == batch }

    fun missingAdapters(): List<ConnectorRolloutEntry> =
        all().filter { it.readiness != ConnectorAdapterReadiness.LIVE }
}
