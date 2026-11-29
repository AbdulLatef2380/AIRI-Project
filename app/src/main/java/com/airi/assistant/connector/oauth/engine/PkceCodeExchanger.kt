package com.airi.assistant.connector.oauth.engine

import org.json.JSONObject
import java.io.IOException

sealed interface CodeExchangeResult {
    data class Success(val tokens: OAuthTokenSet) : CodeExchangeResult
    data class Failure(val code: String, val retryable: Boolean) : CodeExchangeResult
}

/** Public-client authorization-code exchange (PKCE, no client secret). */
class PkceCodeExchanger(
    private val transport: OAuthHttpTransport,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun exchange(
        spec: PkceProviderSpec,
        clientId: String,
        redirectUri: String,
        code: String,
        codeVerifier: String,
    ): CodeExchangeResult {
        val response = try {
            transport.postForm(
                spec.tokenUrl,
                mapOf(
                    "grant_type" to "authorization_code",
                    "client_id" to clientId,
                    "code" to code,
                    "redirect_uri" to redirectUri,
                    "code_verifier" to codeVerifier,
                ),
            )
        } catch (_: IOException) {
            return CodeExchangeResult.Failure("network_error", retryable = true)
        }
        val json = runCatching { JSONObject(response.body) }.getOrNull()
        // Slack signals failure with HTTP 200 + ok=false; others use an `error` member.
        val failed = json?.has("error") == true || json?.optBoolean("ok", true) == false
        if (failed || response.status !in 200..299) {
            return CodeExchangeResult.Failure(
                if (response.status == 429 || response.status in 500..599) "provider_unavailable" else "token_exchange_rejected",
                retryable = response.status == 429 || response.status in 500..599,
            )
        }
        val source = spec.tokenResponseUnwrap?.invoke(json ?: JSONObject()) ?: json
        val tokens = source?.let { OAuthTokenSet.fromTokenResponse(it, clock()) }
            ?: return CodeExchangeResult.Failure("token_response_malformed", retryable = false)
        return CodeExchangeResult.Success(tokens)
    }
}
