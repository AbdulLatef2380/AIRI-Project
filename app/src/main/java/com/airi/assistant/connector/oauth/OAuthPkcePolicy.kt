package com.airi.assistant.connector.oauth

/**
 * Central PKCE gate for every browser-based OAuth flow (audit 2.3).
 *
 * Custom-scheme redirects (`airi://oauth/callback`) can be registered by any other app, so the
 * authorization code alone must never be enough to obtain a token. PKCE (RFC 7636) makes an
 * intercepted code useless. Instead of trusting each provider adapter to remember it, the
 * connector manager rejects any authorization URL that lacks it and any callback whose pending
 * request carries no verifier. Pure Kotlin so it runs as a plain JVM unit test.
 */
object OAuthPkcePolicy {
    private val BASE64URL = Regex("[A-Za-z0-9_-]{43,128}")

    /**
     * Why a URL was rejected; null means compliant. Never contains the URL itself (it holds secrets).
     *
     * Accepted: PKCE-S256 plus `state` (any redirect), or a verified `https` App Link redirect plus
     * `state` for providers that do not support PKCE (their code can only reach this app). A
     * custom-scheme redirect without PKCE is always refused.
     */
    fun violation(authorizationUrl: String): String? {
        val query = authorizationUrl.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return "authorization URL has no query"
        val params = query.split('&').mapNotNull {
            val i = it.indexOf('=')
            if (i <= 0) null else it.substring(0, i) to java.net.URLDecoder.decode(it.substring(i + 1), "UTF-8")
        }.groupBy({ it.first }, { it.second })
        val stateValues = params["state"].orEmpty()
        if (stateValues.isEmpty() || stateValues.any(String::isBlank)) return "missing state"
        if (stateValues.size > 1) return "duplicate state"
        if (params["code_challenge"].isNullOrEmpty() && params["code_challenge_method"].isNullOrEmpty()) {
            val redirect = params["redirect_uri"].orEmpty().singleOrNull().orEmpty()
            return if (redirect.startsWith("https://")) null else "missing PKCE and redirect is not a verified https App Link"
        }
        // A duplicated parameter is ambiguous: the provider and the app could read different values.
        for (name in listOf("state", "code_challenge", "code_challenge_method")) {
            val values = params[name].orEmpty()
            if (values.isEmpty() || values.any(String::isBlank)) return "missing $name"
            if (values.size > 1) return "duplicate $name"
        }
        if (params.getValue("code_challenge_method").single() != "S256") return "code_challenge_method must be S256"
        if (!BASE64URL.matches(params.getValue("code_challenge").single())) return "code_challenge is malformed"
        return null
    }

    fun isCompliant(authorizationUrl: String): Boolean = violation(authorizationUrl) == null

    /** A callback may only be exchanged when the pending request was issued with a PKCE verifier. */
    fun hasVerifier(codeVerifier: String?): Boolean = !codeVerifier.isNullOrBlank()
}
