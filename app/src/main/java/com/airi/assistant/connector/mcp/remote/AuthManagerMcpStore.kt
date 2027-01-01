package com.airi.assistant.connector.mcp.remote

import com.airi.assistant.connector.ConnectorAuthManager
import com.airi.assistant.connector.oauth.engine.OAuthTokenSet
import org.json.JSONObject

/**
 * [McpAuthStore] on the encrypted [ConnectorAuthManager]. The `mcp_` namespace keeps MCP tokens apart
 * from REST tokens of the same provider, which are not interchangeable.
 */
class AuthManagerMcpStore(private val authManager: ConnectorAuthManager) : McpAuthStore {
    private fun slot(connectorId: String) = "mcp_$connectorId"

    override fun registration(connectorId: String): McpClientRegistration? = runCatching {
        val json = JSONObject(authManager.getCredential(slot(connectorId), "registration") ?: return null)
        McpClientRegistration(
            issuer = json.getString("issuer"),
            clientId = json.getString("client_id"),
            redirectUri = json.getString("redirect_uri"),
            tokenEndpoint = json.getString("token_endpoint"),
            resource = json.getString("resource"),
            issRequired = json.optBoolean("iss_required", false),
        )
    }.getOrNull()

    override fun saveRegistration(connectorId: String, registration: McpClientRegistration): Boolean =
        authManager.storeCredential(
            slot(connectorId),
            "registration",
            JSONObject()
                .put("issuer", registration.issuer)
                .put("client_id", registration.clientId)
                .put("redirect_uri", registration.redirectUri)
                .put("token_endpoint", registration.tokenEndpoint)
                .put("resource", registration.resource)
                .put("iss_required", registration.issRequired)
                .toString(),
        )

    override fun clearRegistration(connectorId: String) {
        authManager.clearCredential(slot(connectorId), "registration")
    }

    /** One value, so a rotated refresh token and its access token are committed atomically. */
    override fun tokens(connectorId: String): OAuthTokenSet? =
        authManager.getCredential(slot(connectorId), "tokens")?.let(OAuthTokenSet::fromJson)

    override fun saveTokens(connectorId: String, tokens: OAuthTokenSet): Boolean =
        authManager.storeCredential(slot(connectorId), "tokens", tokens.toJson())

    override fun clearTokens(connectorId: String): Boolean = authManager.clearCredential(slot(connectorId), "tokens")

    override fun toolsJson(connectorId: String): String? = authManager.getCredential(slot(connectorId), "tools")

    override fun saveToolsJson(connectorId: String, json: String?) {
        if (json == null) authManager.clearCredential(slot(connectorId), "tools")
        else authManager.storeCredential(slot(connectorId), "tools", json)
    }
}
