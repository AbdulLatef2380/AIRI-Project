package com.airi.assistant.connector

/** Honest readiness states for catalog entries. A catalog entry is not an executable connector. */
enum class ConnectorAvailability {
    READY,
    PARTIAL,
    COMING_SOON,
}

enum class ConnectorAuthenticationType {
    OAUTH2,
    /** Authorization-code OAuth whose token exchange is brokered server-side. */
    OAUTH2_CONFIDENTIAL,
    API_KEY,
    PERSONAL_ACCESS_TOKEN,
    OAUTH2_AND_API,
    MCP,
    WEBHOOK,
    LOCAL,
    NONE,
}

enum class ConnectorPermissionLevel {
    READ,
    WRITE,
    DESTRUCTIVE,
    ADMIN,
}

data class ConnectorCapability(
    val id: String,
    val description: String,
    val permission: ConnectorPermissionLevel = ConnectorPermissionLevel.READ,
    val requiresConfirmation: Boolean = permission != ConnectorPermissionLevel.READ,
)

/**
 * Provider-facing catalog metadata. This is deliberately separate from [Connector]
 * so Coming Soon entries cannot accidentally be invoked as live integrations.
 */
data class ConnectorDefinition(
    val id: String,
    val name: String,
    val displayName: String = name,
    val description: String,
    val longDescription: String = description,
    val category: String,
    val provider: String,
    val icon: String? = null,
    val version: String = "1.0",
    val author: String = "AIRI",
    val website: String? = null,
    val privacyPolicyUrl: String? = null,
    val documentationUrl: String? = null,
    val connectorType: ConnectorType,
    val authenticationType: ConnectorAuthenticationType,
    val capabilities: List<ConnectorCapability> = emptyList(),
    val requiredScopes: List<String> = emptyList(),
    val optionalScopes: List<String> = emptyList(),
    val permissions: List<ConnectorPermissionLevel> = emptyList(),
    val status: ConnectorAvailability,
    val enabled: Boolean = status != ConnectorAvailability.COMING_SOON,
    val requiresUserConfirmation: Boolean = capabilities.any { it.requiresConfirmation },
    val supportedPlatforms: Set<String> = setOf("android"),
    val supportedActions: List<String> = emptyList(),
    val supportedTriggers: List<String> = emptyList(),
    val limitations: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
)

/**
 * Central catalog. Entries marked Coming Soon are descriptive only and are never
 * registered as executable connectors until a real adapter and tests exist.
 */
object OfficialConnectorCatalog {
    private fun soon(
        id: String,
        name: String,
        category: String,
        auth: ConnectorAuthenticationType,
        provider: String = name,
        website: String,
        tags: List<String> = emptyList(),
    ) = ConnectorDefinition(
        id = id,
        name = name,
        description = "$name integration for AIRI.",
        longDescription = "The AIRI connector for $name will expose only capabilities verified against the provider's official API.",
        category = category,
        provider = provider,
        website = website,
        connectorType = ConnectorType.APP,
        authenticationType = auth,
        status = ConnectorAvailability.COMING_SOON,
        tags = tags.ifEmpty { listOf(name.lowercase()) },
        limitations = listOf("Official provider credentials and an AIRI adapter are required before this connector can be enabled."),
    )

    private fun partial(
        id: String,
        name: String,
        category: String,
        auth: ConnectorAuthenticationType,
        provider: String = name,
        website: String,
        docs: String? = null,
        capabilities: List<ConnectorCapability> = emptyList(),
        requiredScopes: List<String> = emptyList(),
        optionalScopes: List<String> = emptyList(),
        tags: List<String> = emptyList(),
        limitations: List<String> = emptyList(),
    ) = ConnectorDefinition(
        id = id,
        name = name,
        description = "$name integration for AIRI.",
        longDescription = "A real AIRI adapter exists, but production readiness still requires provider configuration and the validation gates listed below.",
        category = category,
        provider = provider,
        website = website,
        documentationUrl = docs,
        connectorType = ConnectorType.APP,
        authenticationType = auth,
        capabilities = capabilities,
        requiredScopes = requiredScopes,
        optionalScopes = optionalScopes,
        permissions = capabilities.map { it.permission }.distinct(),
        status = ConnectorAvailability.PARTIAL,
        tags = tags.ifEmpty { listOf(name.lowercase()) },
        limitations = limitations + "Provider sandbox and credentialed-device evidence are still required before Ready.",
    )

    private fun tokenReadOnly(
        id: String,
        name: String,
        category: String,
        auth: ConnectorAuthenticationType,
        provider: String = name,
        website: String,
        docs: String,
        capabilityId: String,
        capabilityDescription: String,
        credentialNote: String,
        tags: List<String>,
    ) = partial(
        id = id,
        name = name,
        category = category,
        auth = auth,
        provider = provider,
        website = website,
        docs = docs,
        capabilities = listOf(ConnectorCapability(capabilityId, capabilityDescription)),
        tags = tags,
        limitations = listOf("Read-only first slice; $credentialNote"),
    )

    val all: List<ConnectorDefinition> = listOf(
        partial("google_gmail", "Gmail", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://mail.google.com", capabilities = listOf(ConnectorCapability("email.read", "Read authorized mail")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_GMAIL_READONLY), tags = listOf("email", "mail", "google")),
        partial("google_calendar", "Google Calendar", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://calendar.google.com", capabilities = listOf(ConnectorCapability("calendar.read", "Read authorized events")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_CALENDAR_EVENTS_OWNED_READONLY), tags = listOf("calendar", "schedule", "google")),
        partial("google_drive", "Google Drive", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://drive.google.com", capabilities = listOf(ConnectorCapability("drive.read", "Search authorized files")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_DRIVE_METADATA_READONLY), tags = listOf("files", "storage", "google")),
        partial("google_docs", "Google Docs", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://docs.google.com", docs = "https://developers.google.com/docs/api", capabilities = listOf(ConnectorCapability("documents.read", "Read an authorized document")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_DOCS_READONLY), tags = listOf("documents", "google"), limitations = listOf("Read-only document content.")),
        partial("google_sheets", "Google Sheets", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://sheets.google.com", docs = "https://developers.google.com/sheets/api", capabilities = listOf(ConnectorCapability("spreadsheets.read", "Read an authorized range")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_SHEETS_READONLY), tags = listOf("spreadsheets", "google"), limitations = listOf("Read-only cell values.")),
        partial("google_contacts", "Google Contacts", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://contacts.google.com", docs = "https://developers.google.com/people", capabilities = listOf(ConnectorCapability("contacts.read", "Read authorized contacts")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_CONTACTS_READONLY), tags = listOf("contacts", "google"), limitations = listOf("Read-only contact listing.")),
        partial("google_tasks", "Google Tasks", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://tasks.google.com", docs = "https://developers.google.com/tasks", capabilities = listOf(ConnectorCapability("tasks.read", "Read authorized tasks")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_TASKS_READONLY), tags = listOf("tasks", "google"), limitations = listOf("Read-only default task list.")),
        partial("google_meet", "Google Meet", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://workspace.google.com", capabilities = listOf(ConnectorCapability("meetings.read", "Read authorized meetings")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_MEET_READONLY), tags = listOf("meetings", "google"), limitations = listOf("Read-only.")),
        partial("microsoft_outlook", "Outlook Mail", "Microsoft", ConnectorAuthenticationType.OAUTH2, "Microsoft", "https://outlook.live.com", docs = "https://learn.microsoft.com/en-us/graph/api/user-list-messages", capabilities = listOf(ConnectorCapability("outlook.mail.read", "Read the signed-in user's mail")), requiredScopes = listOf(ConnectorProviderScopes.MICROSOFT_USER_READ, ConnectorProviderScopes.MICROSOFT_MAIL_READ_BASIC), tags = listOf("email", "mail", "microsoft"), limitations = listOf("Requires an Entra public client id and the registered AIRI redirect URI.")),
        partial("microsoft_calendar", "Outlook Calendar", "Microsoft", ConnectorAuthenticationType.OAUTH2, "Microsoft", "https://outlook.live.com/calendar", docs = "https://learn.microsoft.com/en-us/graph/api/user-list-events", capabilities = listOf(ConnectorCapability("outlook.calendar.read", "Read the signed-in user's calendar")), requiredScopes = listOf(ConnectorProviderScopes.MICROSOFT_USER_READ, ConnectorProviderScopes.MICROSOFT_CALENDARS_READ_BASIC), tags = listOf("calendar", "microsoft"), limitations = listOf("Requires an Entra public client id and the registered AIRI redirect URI.")),
        partial("microsoft_onedrive", "OneDrive", "Microsoft", ConnectorAuthenticationType.OAUTH2, "Microsoft", "https://onedrive.live.com", docs = "https://learn.microsoft.com/en-us/graph/api/driveitem-list-children", capabilities = listOf(ConnectorCapability("onedrive.files.read", "List authorized OneDrive files")), requiredScopes = listOf(ConnectorProviderScopes.MICROSOFT_USER_READ, ConnectorProviderScopes.MICROSOFT_FILES_READ), tags = listOf("files", "storage", "microsoft"), limitations = listOf("Read-only first slice: root and selected folder listing only.")),
        partial("microsoft_teams", "Microsoft Teams", "Microsoft", ConnectorAuthenticationType.OAUTH2, "Microsoft", "https://teams.microsoft.com", docs = "https://learn.microsoft.com/en-us/graph/api/user-list-joinedteams", capabilities = listOf(ConnectorCapability("teams.read", "List teams the signed-in user has joined")), requiredScopes = listOf(ConnectorProviderScopes.MICROSOFT_USER_READ, ConnectorProviderScopes.MICROSOFT_TEAM_READ_BASIC_ALL), tags = listOf("communication", "microsoft"), limitations = listOf("Read-only first slice: joined team metadata only.", "Microsoft Graph joined-team listing is not supported for personal Microsoft accounts.")),
        partial(
            "microsoft_sharepoint",
            "SharePoint",
            "Microsoft",
            ConnectorAuthenticationType.OAUTH2,
            "Microsoft",
            "https://www.sharepoint.com",
            docs = "https://learn.microsoft.com/en-us/graph/api/resources/sharepoint",
            capabilities = listOf(
                ConnectorCapability("sharepoint.site.read", "Read the signed-in user's root SharePoint site"),
                ConnectorCapability("sharepoint.files.read", "List files in a selected SharePoint site", ConnectorPermissionLevel.READ),
            ),
            requiredScopes = listOf(ConnectorProviderScopes.MICROSOFT_USER_READ, ConnectorProviderScopes.MICROSOFT_SITES_READ),
            tags = listOf("files", "microsoft", "sharepoint"),
            limitations = listOf("Read-only first slice: root site metadata and files from a selected site."),
        ),
        partial("microsoft_todo", "Microsoft To Do", "Microsoft", ConnectorAuthenticationType.OAUTH2, "Microsoft", "https://to-do.live.com", docs = "https://learn.microsoft.com/en-us/graph/api/resources/todotask", capabilities = listOf(ConnectorCapability("todo.read", "Read the signed-in user's To Do tasks")), requiredScopes = listOf(ConnectorProviderScopes.MICROSOFT_USER_READ, ConnectorProviderScopes.MICROSOFT_TASKS_READ), tags = listOf("tasks", "microsoft"), limitations = listOf("Read-only task lists and tasks.")),
        partial("github", "GitHub", "Development", ConnectorAuthenticationType.OAUTH2_CONFIDENTIAL, website = "https://github.com", docs = "https://docs.github.com", capabilities = listOf(ConnectorCapability("repositories.read", "Read repositories"), ConnectorCapability("issues.read", "Read issues")), tags = listOf("git", "code", "development"), limitations = listOf("Authorization is project-scoped and must complete through AIRI's server-side GitHub broker; personal access token forms are not accepted.")),
        tokenReadOnly("gitlab", "GitLab", "Development", ConnectorAuthenticationType.PERSONAL_ACCESS_TOKEN, website = "https://gitlab.com", docs = "https://docs.gitlab.com/api/user/", capabilityId = "projects.read", capabilityDescription = "List authorized projects", credentialNote = "requires a GitLab token with read_api scope", tags = listOf("git", "code")),
        soon("bitbucket", "Bitbucket", "Development", ConnectorAuthenticationType.OAUTH2_AND_API, website = "https://bitbucket.org", tags = listOf("git", "code", "development")),
        tokenReadOnly("figma", "Figma", "Design", ConnectorAuthenticationType.PERSONAL_ACCESS_TOKEN, website = "https://www.figma.com", docs = "https://www.figma.com/developers/api#auth", capabilityId = "identity.read", capabilityDescription = "Read the authorized Figma identity", credentialNote = "requires a Figma personal access token", tags = listOf("design", "files")),
        partial("jira", "Jira", "Development", ConnectorAuthenticationType.MCP, website = "https://www.atlassian.com", capabilities = listOf(ConnectorCapability("issues.read", "Read authorized issues"), ConnectorCapability("issues.write", "Change issues", ConnectorPermissionLevel.WRITE, true)), tags = listOf("issues", "mcp")),
        partial("linear", "Linear", "Development", ConnectorAuthenticationType.MCP, website = "https://linear.app", docs = "https://linear.app/docs/mcp", capabilities = listOf(ConnectorCapability("issues.read", "Read authorized issues and projects"), ConnectorCapability("issues.write", "Create or update issues", ConnectorPermissionLevel.WRITE, true)), tags = listOf("issues", "development")),
        tokenReadOnly("slack", "Slack", "Communication", ConnectorAuthenticationType.API_KEY, website = "https://slack.com", docs = "https://api.slack.com/methods/auth.test", capabilityId = "workspace.read", capabilityDescription = "Read the authorized Slack workspace identity", credentialNote = "requires an OAuth access token with identity/read scopes", tags = listOf("chat", "messaging")),
        tokenReadOnly("discord", "Discord", "Communication", ConnectorAuthenticationType.API_KEY, website = "https://discord.com", docs = "https://discord.com/developers/docs/resources/user", capabilityId = "guilds.read", capabilityDescription = "List the servers of the authorized account", credentialNote = "requires Discord authorization", tags = listOf("chat", "messaging")),
        partial("telegram", "Telegram", "Communication", ConnectorAuthenticationType.API_KEY, website = "https://telegram.org", docs = "https://core.telegram.org/bots/api", capabilities = listOf(ConnectorCapability("messages.send", "Send a message", ConnectorPermissionLevel.WRITE, true)), tags = listOf("chat", "messaging")),
        partial("notion", "Notion", "Productivity", ConnectorAuthenticationType.MCP, website = "https://www.notion.so", docs = "https://developers.notion.com", capabilities = listOf(ConnectorCapability("pages.read", "Read authorized pages"), ConnectorCapability("pages.create", "Create a page", ConnectorPermissionLevel.WRITE, true)), tags = listOf("knowledge", "notes")),
        soon("whatsapp_business", "WhatsApp Business", "Communication", ConnectorAuthenticationType.OAUTH2, provider = "Meta", website = "https://business.whatsapp.com", tags = listOf("whatsapp", "messaging")),
        soon("trello", "Trello", "Productivity", ConnectorAuthenticationType.OAUTH2, website = "https://trello.com", tags = listOf("boards", "tasks")),
        tokenReadOnly("asana", "Asana", "Productivity", ConnectorAuthenticationType.PERSONAL_ACCESS_TOKEN, website = "https://asana.com", docs = "https://developers.asana.com/reference/users-me", capabilityId = "profile.read", capabilityDescription = "Read the authorized Asana profile", credentialNote = "requires an Asana personal access token", tags = listOf("tasks", "projects")),
        soon("clickup", "ClickUp", "Productivity", ConnectorAuthenticationType.OAUTH2_AND_API, website = "https://clickup.com", tags = listOf("tasks", "projects")),
        partial("monday", "Monday.com", "Productivity", ConnectorAuthenticationType.MCP, website = "https://monday.com", capabilities = listOf(ConnectorCapability("boards.read", "Read authorized boards"), ConnectorCapability("boards.write", "Change boards", ConnectorPermissionLevel.WRITE, true)), tags = listOf("boards", "mcp")),
        tokenReadOnly("todoist", "Todoist", "Productivity", ConnectorAuthenticationType.API_KEY, website = "https://todoist.com", docs = "https://developer.todoist.com/rest/v2/", capabilityId = "tasks.read", capabilityDescription = "List authorized Todoist tasks", credentialNote = "requires a Todoist API token", tags = listOf("tasks", "todo")),
        partial(
            "dropbox",
            "Dropbox",
            "Files",
            ConnectorAuthenticationType.OAUTH2,
            website = "https://www.dropbox.com",
            docs = "https://docs.dropboxapi.com/dropbox-api/docs/oauth",
            capabilities = listOf(
                ConnectorCapability("account.read", "Read the authorized Dropbox account"),
                ConnectorCapability("files.metadata.read", "List, search, and inspect authorized file metadata"),
                ConnectorCapability("files.content.read", "Create a temporary link for an authorized file"),
            ),
            requiredScopes = listOf(ConnectorProviderScopes.DROPBOX_ACCOUNT_INFO_READ, ConnectorProviderScopes.DROPBOX_FILES_METADATA_READ),
            optionalScopes = listOf(ConnectorProviderScopes.DROPBOX_FILES_CONTENT_READ),
            tags = listOf("files", "storage"),
            limitations = listOf("Read-only first slice; file mutations are not exposed until typed approval and continuation are implemented."),
        ),
        partial(
            "box",
            "Box",
            "Files",
            ConnectorAuthenticationType.OAUTH2,
            website = "https://www.box.com",
            docs = "https://developer.box.com/guides/authentication/oauth2",
            capabilities = listOf(
                ConnectorCapability("account.read", "Read the authorized Box user"),
                ConnectorCapability("files.metadata.read", "List and inspect authorized Box file metadata"),
                ConnectorCapability("files.search.read", "Search authorized Box content"),
            ),
            requiredScopes = listOf(ConnectorProviderScopes.BOX_ROOT_READONLY),
            tags = listOf("files", "storage"),
            limitations = listOf("Read-only metadata and search first slice. Box download requires root_readwrite according to Box documentation and is not exposed.", "OAuth code exchange requires AIRI's server-side confidential broker; the Box client secret is never shipped in Android."),
        ),
        soon("canva", "Canva", "Design", ConnectorAuthenticationType.OAUTH2, website = "https://www.canva.com", tags = listOf("design")),
        tokenReadOnly("airtable", "Airtable", "Automation", ConnectorAuthenticationType.OAUTH2, website = "https://www.airtable.com", docs = "https://airtable.com/developers/web/api/oauth-reference", capabilityId = "bases.read", capabilityDescription = "List the Airtable bases the authorized user granted", credentialNote = "authorizes through Airtable OAuth (PKCE) with schema.bases:read", tags = listOf("data", "automation")),
        partial("zapier", "Zapier", "Automation", ConnectorAuthenticationType.OAUTH2, website = "https://zapier.com", docs = "https://docs.zapier.com/powered-by-zapier/api-reference/oauth-scopes", requiredScopes = listOf(ConnectorProviderScopes.ZAPIER_ZAP_READ), tags = listOf("automation", "webhook")),
        tokenReadOnly("zoom", "Zoom", "Meetings", ConnectorAuthenticationType.OAUTH2, website = "https://zoom.us", docs = "https://developers.zoom.us/docs/integrations/oauth/", capabilityId = "meetings.read", capabilityDescription = "List the authorized user's upcoming Zoom meetings", credentialNote = "authorizes through Zoom OAuth (PKCE); scopes come from the AIRI app registration", tags = listOf("meetings", "video")),
        partial("sentry", "Sentry", "Development", ConnectorAuthenticationType.MCP, website = "https://sentry.io", capabilities = listOf(ConnectorCapability("errors.read", "Read authorized errors"), ConnectorCapability("errors.write", "Change errors", ConnectorPermissionLevel.WRITE, true)), tags = listOf("errors", "mcp")),
        partial("cloudflare", "Cloudflare", "Development", ConnectorAuthenticationType.MCP, website = "https://www.cloudflare.com", capabilities = listOf(ConnectorCapability("resources.read", "Read authorized resources"), ConnectorCapability("resources.write", "Change resources", ConnectorPermissionLevel.WRITE, true)), tags = listOf("resources", "mcp")),
        partial("supabase", "Supabase", "Data", ConnectorAuthenticationType.MCP, website = "https://supabase.com", capabilities = listOf(ConnectorCapability("databases.read", "Read authorized databases"), ConnectorCapability("databases.write", "Change databases", ConnectorPermissionLevel.WRITE, true)), tags = listOf("databases", "mcp")),
        partial("neon", "Neon", "Data", ConnectorAuthenticationType.MCP, website = "https://neon.tech", capabilities = listOf(ConnectorCapability("databases.read", "Read authorized databases"), ConnectorCapability("databases.write", "Change databases", ConnectorPermissionLevel.WRITE, true)), tags = listOf("databases", "mcp")),
        partial("intercom", "Intercom", "Business", ConnectorAuthenticationType.MCP, website = "https://www.intercom.com", capabilities = listOf(ConnectorCapability("conversations.read", "Read authorized conversations"), ConnectorCapability("conversations.write", "Change conversations", ConnectorPermissionLevel.WRITE, true)), tags = listOf("conversations", "mcp")),
        partial("webflow", "Webflow", "Design", ConnectorAuthenticationType.MCP, website = "https://webflow.com", capabilities = listOf(ConnectorCapability("sites.read", "Read authorized sites"), ConnectorCapability("sites.write", "Change sites", ConnectorPermissionLevel.WRITE, true)), tags = listOf("sites", "mcp")),
        partial("paypal", "PayPal", "Business", ConnectorAuthenticationType.MCP, website = "https://www.paypal.com", capabilities = listOf(ConnectorCapability("invoices.read", "Read authorized invoices"), ConnectorCapability("invoices.write", "Change invoices", ConnectorPermissionLevel.WRITE, true)), tags = listOf("invoices", "mcp")),
        partial("stripe", "Stripe", "Business", ConnectorAuthenticationType.MCP, website = "https://stripe.com", capabilities = listOf(ConnectorCapability("payments.read", "Read authorized payments"), ConnectorCapability("payments.write", "Change payments", ConnectorPermissionLevel.WRITE, true)), tags = listOf("payments", "mcp")),
        partial("wix", "Wix", "Business", ConnectorAuthenticationType.MCP, website = "https://www.wix.com", capabilities = listOf(ConnectorCapability("sites.read", "Read authorized sites"), ConnectorCapability("sites.write", "Change sites", ConnectorPermissionLevel.WRITE, true)), tags = listOf("sites", "mcp")),
        partial("miro", "Miro", "Design", ConnectorAuthenticationType.MCP, website = "https://developers.miro.com/docs/miro-mcp", capabilities = listOf(ConnectorCapability("boards.read", "Read authorized boards"), ConnectorCapability("boards.write", "Change boards", ConnectorPermissionLevel.WRITE, true)), tags = listOf("boards", "mcp")),
        partial("posthog", "PostHog", "Data", ConnectorAuthenticationType.MCP, website = "https://posthog.com", capabilities = listOf(ConnectorCapability("analytics.read", "Read authorized analytics"), ConnectorCapability("analytics.write", "Change analytics", ConnectorPermissionLevel.WRITE, true)), tags = listOf("analytics", "mcp")),
        partial("google_slides", "Google Slides", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://workspace.google.com", capabilities = listOf(ConnectorCapability("presentations.read", "Read authorized presentations")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_SLIDES_READONLY), tags = listOf("presentations", "google"), limitations = listOf("Read-only.")),
        partial("google_forms", "Google Forms", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://workspace.google.com", capabilities = listOf(ConnectorCapability("forms.read", "Read authorized forms")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_FORMS_READONLY), tags = listOf("forms", "google"), limitations = listOf("Read-only.")),
        partial("google_youtube", "YouTube", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://workspace.google.com", capabilities = listOf(ConnectorCapability("playlists.read", "Read authorized playlists")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_YOUTUBE_READONLY), tags = listOf("playlists", "google"), limitations = listOf("Read-only.")),
        partial("google_analytics", "Google Analytics", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://workspace.google.com", capabilities = listOf(ConnectorCapability("analytics.read", "Read authorized analytics")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_ANALYTICS_READONLY), tags = listOf("analytics", "google"), limitations = listOf("Read-only.")),
        partial("google_search_console", "Search Console", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://workspace.google.com", capabilities = listOf(ConnectorCapability("sites.read", "Read authorized sites")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_SEARCH_CONSOLE_READONLY), tags = listOf("sites", "google"), limitations = listOf("Read-only.")),
        partial("google_classroom", "Google Classroom", "Google", ConnectorAuthenticationType.OAUTH2, "Google", "https://workspace.google.com", capabilities = listOf(ConnectorCapability("courses.read", "Read authorized courses")), requiredScopes = listOf(ConnectorProviderScopes.GOOGLE_CLASSROOM_READONLY), tags = listOf("courses", "google"), limitations = listOf("Read-only.")),
    )

    private val byId = all.associateBy { it.id }
    fun get(id: String): ConnectorDefinition? = byId[id]
    fun search(query: String): List<ConnectorDefinition> {
        val q = query.trim()
        if (q.isEmpty()) return all
        return all.filter { definition ->
            listOf(definition.id, definition.name, definition.displayName, definition.description, definition.category, definition.provider)
                .any { it.contains(q, ignoreCase = true) } || definition.tags.any { it.contains(q, ignoreCase = true) } || definition.capabilities.any { it.id.contains(q, ignoreCase = true) }
        }
    }
}

fun ConnectorDefinition.toConnectorMeta(): ConnectorMeta = ConnectorMeta(
    id = id,
    name = displayName,
    description = description,
    type = connectorType,
    iconUrl = icon,
    tags = tags,
    provider = provider,
    category = category,
    authenticationType = authenticationType,
    capabilities = capabilities,
    availability = status,
    website = website,
    privacyPolicyUrl = privacyPolicyUrl,
    documentationUrl = documentationUrl,
    runtimeId = runtimeConnectorId(),
    catalogId = id,
)

/** Catalog surfaces that share one first-class provider adapter. */
fun ConnectorDefinition.runtimeConnectorId(): String = ConnectorRuntimeDescriptors.runtimeIdFor(id)

fun ConnectorMeta.withCatalogDefinition(definition: ConnectorDefinition): ConnectorMeta = copy(
    id = definition.id,
    name = definition.displayName,
    description = definition.description,
    type = definition.connectorType,
    runtimeId = definition.runtimeConnectorId(),
    catalogId = definition.id,
    provider = definition.provider,
    category = definition.category,
    authenticationType = definition.authenticationType,
    capabilities = definition.capabilities,
    availability = definition.status,
    website = definition.website ?: website,
    privacyPolicyUrl = definition.privacyPolicyUrl ?: privacyPolicyUrl,
    documentationUrl = definition.documentationUrl ?: documentationUrl,
    tags = (tags + definition.tags).distinct(),
)
