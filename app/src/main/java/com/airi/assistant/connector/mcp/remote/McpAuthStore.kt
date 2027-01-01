package com.airi.assistant.connector.mcp.remote

import com.airi.assistant.connector.oauth.engine.OAuthTokenSet

/** The client identity AIRI uses with one authorization server. */
data class McpClientRegistration(
    val issuer: String,
    val clientId: String,
    val redirectUri: String,
    val tokenEndpoint: String,
    val resource: String,
    /** The server advertises `iss` in authorization responses, so a callback without it is refused. */
    val issRequired: Boolean = false,
)

/** Encrypted per-connector persistence. Writes return true only when durably committed. */
interface McpAuthStore {
    fun registration(connectorId: String): McpClientRegistration?
    fun saveRegistration(connectorId: String, registration: McpClientRegistration): Boolean
    fun clearRegistration(connectorId: String)
    fun tokens(connectorId: String): OAuthTokenSet?
    fun saveTokens(connectorId: String, tokens: OAuthTokenSet): Boolean
    fun clearTokens(connectorId: String): Boolean
    fun toolsJson(connectorId: String): String?
    fun saveToolsJson(connectorId: String, json: String?)
}
