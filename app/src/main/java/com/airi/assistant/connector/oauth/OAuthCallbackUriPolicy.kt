package com.airi.assistant.connector.oauth

/**
 * Structural allowlist for the OAuth redirect handled by MainActivity.
 * Query values are validated by OAuthStateRegistry and the connector manager;
 * this policy deliberately never reads or logs code/state values.
 */
object OAuthCallbackUriPolicy {
    const val SCHEME = "airi"
    const val HOST = "oauth"
    const val PATH = "/callback"

    fun accepts(scheme: String?, host: String?, path: String?, fragment: String?): Boolean =
        scheme == SCHEME && host == HOST && path == PATH && fragment == null

    const val APP_LINK_SCHEME = "https"
    /** Must equal OAuthRedirectResolver.APP_LINK_PATH and the manifest android:path. */
    const val APP_LINK_PATH = "/oauth/callback"

    /**
     * Same structural allowlist, plus the verified https App Link `https://<appLinkHost>/oauth/callback`.
     * [appLinkHost] is the build-configured host; a blank or placeholder host never matches.
     */
    fun accepts(scheme: String?, host: String?, path: String?, fragment: String?, appLinkHost: String): Boolean {
        if (accepts(scheme, host, path, fragment)) return true
        val configured = appLinkHost.trim().lowercase()
        if (configured.isEmpty() || configured.endsWith(".invalid")) return false
        return scheme == APP_LINK_SCHEME && host?.lowercase() == configured && path == APP_LINK_PATH && fragment == null
    }
}
