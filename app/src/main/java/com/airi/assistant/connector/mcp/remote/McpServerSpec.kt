package com.airi.assistant.connector.mcp.remote

/**
 * One hosted MCP server that AIRI can connect to with a single tap: the app registers itself with
 * the server's authorization server (RFC 7591), so no Client ID, secret or AIRI backend is needed.
 */
data class McpServerSpec(
    /** Registry runtime id. */
    val connectorId: String,
    /** Catalog surface whose access profile governs the tools. */
    val surfaceId: String,
    val name: String,
    val serverUrl: String,
)

object McpServerSpecs {
    val notion = McpServerSpec("notion_mcp", "notion", "Notion", "https://mcp.notion.com/mcp")
    val linear = McpServerSpec("linear", "linear", "Linear", "https://mcp.linear.app/mcp")

    val all: List<McpServerSpec> = listOf(
        notion,
        linear,
        McpServerSpec("todoist_mcp", "todoist", "Todoist", "https://ai.todoist.net/mcp"),
        McpServerSpec("miro", "miro", "Miro", "https://mcp.miro.com/"),
        McpServerSpec("jira", "jira", "Jira", "https://mcp.atlassian.com/v2/mcp"),
        McpServerSpec("monday", "monday", "Monday.com", "https://mcp.monday.com/mcp"),
        McpServerSpec("sentry", "sentry", "Sentry", "https://mcp.sentry.dev/mcp"),
        McpServerSpec("cloudflare", "cloudflare", "Cloudflare", "https://mcp.cloudflare.com/mcp"),
        McpServerSpec("supabase", "supabase", "Supabase", "https://mcp.supabase.com/mcp"),
        McpServerSpec("neon", "neon", "Neon", "https://mcp.neon.tech/mcp"),
        McpServerSpec("intercom", "intercom", "Intercom", "https://mcp.intercom.com/mcp"),
        McpServerSpec("webflow", "webflow", "Webflow", "https://mcp.webflow.com/mcp"),
        McpServerSpec("paypal", "paypal", "PayPal", "https://mcp.paypal.com/mcp"),
        McpServerSpec("stripe", "stripe", "Stripe", "https://mcp.stripe.com"),
        McpServerSpec("wix", "wix", "Wix", "https://mcp.wix.com/mcp"),
        McpServerSpec("posthog", "posthog", "PostHog", "https://mcp.posthog.com/mcp"),
    )
    fun get(connectorId: String): McpServerSpec? = all.firstOrNull { it.connectorId == connectorId }

    /** Access levels offered before the server's tool list is known. */
    fun permissionsBeforeSignIn(connectorId: String): Set<com.airi.assistant.connector.ConnectorPermissionLevel> =
        if (get(connectorId) == null) emptySet() else setOf(
            com.airi.assistant.connector.ConnectorPermissionLevel.READ,
            com.airi.assistant.connector.ConnectorPermissionLevel.WRITE,
        )
}
