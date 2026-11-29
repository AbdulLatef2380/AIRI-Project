package com.airi.assistant.connector.oauth.engine

import java.net.URLEncoder

/**
 * Pure, JVM-testable builder for authorization-code URLs. It never logs and never embeds a
 * client secret. Values are percent-encoded; parameter order is stable for tests.
 */
object PkceAuthorizationUrl {
    fun build(
        spec: PkceProviderSpec,
        clientId: String,
        redirectUri: String,
        state: String,
        codeChallenge: String,
        scopes: Set<String>,
    ): String {
        val params = linkedMapOf(
            "response_type" to "code",
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "state" to state,
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
        )
        if (scopes.isNotEmpty()) params[spec.scopeParameter] = scopes.sorted().joinToString(spec.scopeSeparator)
        params.putAll(spec.extraAuthorizeParams)
        val query = params.entries.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }
        val sep = if ('?' in spec.authorizeUrl) "&" else "?"
        return spec.authorizeUrl + sep + query
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
