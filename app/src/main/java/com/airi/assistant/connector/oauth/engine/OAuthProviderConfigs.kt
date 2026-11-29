package com.airi.assistant.connector.oauth.engine

/**
 * Provider endpoints as data. Client IDs are public identifiers supplied by CI at build time;
 * they are never entered by the user and no client secret exists here.
 */
object OAuthProviderConfigs {
    const val GITHUB_PROVIDER_ID = "github"
    const val GITHUB_DEVICE_CODE_URL = "https://github.com/login/device/code"
    const val GITHUB_TOKEN_URL = "https://github.com/login/oauth/access_token"

    /**
     * GitHub App device flow. A GitHub App's permissions come from the app registration, not
     * from request scopes, so no scope is sent. Returns null while the Client ID is not configured.
     */
    fun githubDeviceFlow(clientId: String): DeviceFlowProviderConfig? =
        clientId.trim().takeIf { it.isNotEmpty() && !it.endsWith("_PLACEHOLDER") }?.let {
            DeviceFlowProviderConfig(GITHUB_PROVIDER_ID, it, GITHUB_DEVICE_CODE_URL, GITHUB_TOKEN_URL)
        }

    fun githubRefresh(clientId: String): PublicClientRefreshConfig? =
        githubDeviceFlow(clientId)?.let { PublicClientRefreshConfig(it.clientId, GITHUB_TOKEN_URL) }
}
