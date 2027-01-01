package com.airi.assistant.connector

/**
 * Decides whether a screen may ask the user to paste a Token / API key.
 *
 * Product decision (Connector Architecture v2, P0 item 6): a normal user connects with
 * "Connect Account" (choose account, approve) and never handles credentials. Manual
 * credential entry is therefore a developer/diagnostic path only.
 *
 * Nothing is deleted: the dialogs, view-model state and connector classes stay in place
 * so that these connectors keep working for developers and so that the OAuth strategies
 * planned for P2/P3 can replace them one by one. Release builds simply do not offer the
 * entry point and report the connector as "not available right now" instead.
 *
 * Telegram is intentionally not restricted: it has no user OAuth at all (a Bot token from
 * BotFather is its only official credential), so hiding it would remove a working feature
 * without any replacement.
 */
object ManualCredentialEntryPolicy {
    /** Connectors whose only current connect path is a pasted credential and which OAuth will replace. */
    val restrictedConnectorIds: Set<String> = setOf(
        "gitlab", "slack", "discord", "asana", "todoist", "todoist_mcp", "figma",
        // P4: OAuth-only from day one; a pasted token is never offered to release users.
        "airtable", "zoom",
        "notion", "notion_mcp",
    )

    fun isRestricted(connectorId: String): Boolean = connectorId in restrictedConnectorIds

    /** True when the credential dialog may be shown to the current user. */
    fun userEntryAllowed(connectorId: String, debugBuild: Boolean): Boolean =
        !isRestricted(connectorId) || debugBuild

    /**
     * True when ANY of the given ids (catalog id, runtime id) may not receive a pasted
     * credential in this build. Enforced in [ConnectorAuthorizationManager] so that the
     * rule holds for every caller, not only for the dialogs that happen to check it.
     */
    fun blocksCredentialSubmission(debugBuild: Boolean, vararg ids: String): Boolean =
        ids.any { !userEntryAllowed(it, debugBuild) }
}
