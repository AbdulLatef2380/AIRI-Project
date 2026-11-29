package com.airi.assistant.connector.oauth.engine

/**
 * Chooses the redirect URI per provider from what its documentation allows (plan §0 item 5).
 * Pure function: [appLinkHost] is the verified https host (blank when no domain is configured).
 */
object OAuthRedirectResolver {
    const val CUSTOM_SCHEME_REDIRECT = "airi://oauth/callback"
    const val APP_LINK_PATH = "/oauth/callback"

    sealed interface Resolution {
        data class Uri(val value: String) : Resolution
        /** An https App Link host is required first; surfaces as an honest "configuration required". */
        data object AppLinkHostRequired : Resolution
    }

    fun resolve(spec: PkceProviderSpec, appLinkHost: String, allowUnverifiedCustomScheme: Boolean): Resolution =
        resolve(spec.redirect, appLinkHost, allowUnverifiedCustomScheme)

    fun resolve(requirement: RedirectRequirement, appLinkHost: String, allowUnverifiedCustomScheme: Boolean): Resolution {
        val host = appLinkHost.trim().lowercase().takeIf(::isPlainHost)
        val appLink = host?.let { "https://$it$APP_LINK_PATH" }
        return when (requirement) {
            RedirectRequirement.CUSTOM_SCHEME_OK -> Resolution.Uri(CUSTOM_SCHEME_REDIRECT)
            RedirectRequirement.HTTPS_APP_LINK ->
                appLink?.let(Resolution::Uri) ?: Resolution.AppLinkHostRequired
            RedirectRequirement.APP_LINK_PREFERRED ->
                appLink?.let(Resolution::Uri)
                    ?: if (allowUnverifiedCustomScheme) Resolution.Uri(CUSTOM_SCHEME_REDIRECT) else Resolution.AppLinkHostRequired
        }
    }

    /** Hostname only: no scheme, port, path, userinfo, spaces, or the manifest placeholder TLD. */
    fun isPlainHost(host: String): Boolean =
        host.isNotEmpty() && !host.endsWith(".invalid") &&
            Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+").matches(host)
}
