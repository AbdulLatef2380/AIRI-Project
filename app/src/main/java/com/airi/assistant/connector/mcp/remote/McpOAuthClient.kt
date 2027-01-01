package com.airi.assistant.connector.mcp.remote

import com.airi.assistant.connector.oauth.engine.OAuthTokenSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Closed-vocabulary failure: provider text never leaves this layer. */
class McpAuthException(val code: String, val retryable: Boolean = false) : Exception(code)

sealed interface McpAccessToken {
    class Ready(val value: String) : McpAccessToken {
        override fun toString() = "Ready(<redacted>)"
    }
    data object NeedsReauth : McpAccessToken
    data object Transient : McpAccessToken
}

/**
 * OAuth for hosted MCP servers as a public client: protected-resource and authorization-server
 * discovery (RFC 9728 / 8414), client ID metadata documents with dynamic registration (RFC 7591) as fallback, authorization code with PKCE S256,
 * resource indicators (RFC 8707) and rotating refresh tokens. No secret ships in the APK.
 *
 * Every endpoint must be https on the MCP server's own host, so a tampered metadata document cannot
 * send the code or tokens elsewhere. Add an allowlist per spec before adding a server that
 * authorizes on a different host.
 */
class McpOAuthClient(
    private val http: McpHttp,
    private val store: McpAuthStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Metadata(
        val issuer: String,
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        /** Empty when the server does not offer dynamic registration. */
        val registrationEndpoint: String,
        val scopes: Set<String>,
        val resource: String,
        val issParameterSupported: Boolean,
        val clientIdMetadataSupported: Boolean = false,
    )

    suspend fun discover(spec: McpServerSpec): Metadata {
        val server = URI(spec.serverUrl)
        val origin = "${server.scheme}://${server.authority}"
        val protected = getJson("$origin/.well-known/oauth-protected-resource${server.path}")
            ?: getJson("$origin/.well-known/oauth-protected-resource")
        val advertisedResource = protected?.optString("resource").orEmpty()
        val resource = advertisedResource.takeIf { it.isNotEmpty() && onServerHost(spec, it) } ?: spec.serverUrl
        val issuer = (protected?.optJSONArray("authorization_servers")?.optString(0).orEmpty())
            .ifEmpty { origin }.trimEnd('/')
        requireServerHost(spec, issuer)
        val issuerUri = URI(issuer)
        val wellKnown = "${issuerUri.scheme}://${issuerUri.authority}/.well-known/oauth-authorization-server${issuerUri.path}"
        val meta = getJson(wellKnown) ?: throw McpAuthException("mcp_discovery_failed", retryable = true)
        if (meta.optString("issuer").trimEnd('/') != issuer) throw McpAuthException("mcp_discovery_invalid")
        if ("S256" !in meta.optJSONArray("code_challenge_methods_supported").strings()) {
            throw McpAuthException("oauth_pkce_required")
        }
        fun endpoint(name: String): String = meta.optString(name).also {
            if (it.isEmpty()) throw McpAuthException("mcp_discovery_invalid")
            requireServerHost(spec, it)
        }
        return Metadata(
            issuer = issuer,
            authorizationEndpoint = endpoint("authorization_endpoint"),
            tokenEndpoint = endpoint("token_endpoint"),
            registrationEndpoint = meta.optString("registration_endpoint").also {
                if (it.isNotEmpty()) requireServerHost(spec, it)
            },
            scopes = meta.optJSONArray("scopes_supported").strings(),
            resource = resource,
            issParameterSupported = meta.optBoolean("authorization_response_iss_parameter_supported", false),
            clientIdMetadataSupported = meta.optBoolean("client_id_metadata_document_supported", false),
        )
    }

    /**
     * Reuses the stored registration when it still matches; otherwise registers with the first redirect
     * URI the server accepts ([redirectUris] is in preference order).
     */
    suspend fun register(
        spec: McpServerSpec,
        metadata: Metadata,
        redirectUris: List<String>,
        clientMetadataUrl: String = "",
        preRegisteredClientId: String = "",
    ): McpClientRegistration {
        store.registration(spec.connectorId)?.let {
            if (it.issuer == metadata.issuer && it.redirectUri in redirectUris &&
                it.tokenEndpoint == metadata.tokenEndpoint && it.resource == metadata.resource
            ) {
                val current = it.copy(issRequired = metadata.issParameterSupported)
                if (current != it && !store.saveRegistration(spec.connectorId, current)) {
                    throw McpAuthException("secure_storage_unavailable")
                }
                return current
            }
        }
        // A pre-registered public client (build config) is used as-is. It must have been registered
        // with the first redirect URI, which is the verified App Link when one is configured.
        if (preRegisteredClientId.isNotBlank() && redirectUris.isNotEmpty()) {
            val registration = McpClientRegistration(
                metadata.issuer, preRegisteredClientId.trim(), redirectUris.first(), metadata.tokenEndpoint,
                metadata.resource, metadata.issParameterSupported,
            )
            if (!store.saveRegistration(spec.connectorId, registration)) throw McpAuthException("secure_storage_unavailable")
            return registration
        }
        // A hosted client metadata document is preferred: the URL itself is the client_id.
        if (metadata.clientIdMetadataSupported && clientMetadataUrl.startsWith("https://")) {
            val registration = McpClientRegistration(
                metadata.issuer, clientMetadataUrl, redirectUris.first(), metadata.tokenEndpoint,
                metadata.resource, metadata.issParameterSupported,
            )
            if (!store.saveRegistration(spec.connectorId, registration)) throw McpAuthException("secure_storage_unavailable")
            return registration
        }
        if (metadata.registrationEndpoint.isEmpty()) throw McpAuthException("oauth_configuration_invalid")
        var rejected = false
        for (redirect in redirectUris) {
            val request = JSONObject()
                .put("client_name", "AIRI")
                .put("application_type", "native")
                .put("redirect_uris", JSONArray().put(redirect))
                .put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
                .put("response_types", JSONArray().put("code"))
                .put("token_endpoint_auth_method", "none")
            val response = send(
                "POST", metadata.registrationEndpoint,
                mapOf("Content-Type" to "application/json", "Accept" to "application/json"),
                request.toString(),
            )
            if (response.status == 429 || response.status >= 500) throw McpAuthException("provider_unavailable", retryable = true)
            val json = parse(response.body)
            val clientId = json?.optString("client_id").orEmpty()
            if (response.status !in 200..299 || clientId.isEmpty()) {
                rejected = true
                continue
            }
            val registration = McpClientRegistration(
                metadata.issuer, clientId, redirect, metadata.tokenEndpoint, metadata.resource,
                metadata.issParameterSupported,
            )
            if (!store.saveRegistration(spec.connectorId, registration)) throw McpAuthException("secure_storage_unavailable")
            return registration
        }
        throw McpAuthException(if (rejected) "mcp_registration_rejected" else "oauth_configuration_invalid")
    }

    /** [wantsWrite] mirrors the user's access profile; only scopes the server advertises are requested. */
    fun authorizationUrl(
        metadata: Metadata,
        registration: McpClientRegistration,
        state: String,
        codeChallenge: String,
        wantsWrite: Boolean,
    ): String {
        val wanted = if (wantsWrite) listOf("read", "write") else listOf("read")
        val scope = wanted.filter { it in metadata.scopes }.joinToString(" ")
        val params = buildList {
            add("response_type" to "code")
            add("client_id" to registration.clientId)
            add("redirect_uri" to registration.redirectUri)
            add("state" to state)
            add("code_challenge" to codeChallenge)
            add("code_challenge_method" to "S256")
            add("resource" to registration.resource)
            if (scope.isNotEmpty()) add("scope" to scope)
            add("prompt" to "consent")
        }
        val separator = if ('?' in metadata.authorizationEndpoint) "&" else "?"
        return metadata.authorizationEndpoint + separator + form(params)
    }

    /** Exchanges the code and persists the tokens. [callbackIssuer] is `iss` (RFC 9207), required when advertised. */
    suspend fun exchange(spec: McpServerSpec, code: String, codeVerifier: String, callbackIssuer: String?) {
        val registration = store.registration(spec.connectorId) ?: throw McpAuthException("oauth_state_invalid")
        val issuerMissing = callbackIssuer == null && registration.issRequired
        if (issuerMissing || (callbackIssuer != null && callbackIssuer.trimEnd('/') != registration.issuer)) {
            throw McpAuthException("oauth_issuer_mismatch")
        }
        val response = postForm(
            registration.tokenEndpoint,
            listOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "client_id" to registration.clientId,
                "redirect_uri" to registration.redirectUri,
                "code_verifier" to codeVerifier,
                "resource" to registration.resource,
            ),
        )
        val json = parse(response.body)
        if (response.status == 429 || response.status >= 500) throw McpAuthException("provider_unavailable", retryable = true)
        if (response.status !in 200..299 || json == null || json.has("error")) {
            if (json?.optString("error") == "invalid_client") store.clearRegistration(spec.connectorId)
            throw McpAuthException("token_exchange_rejected")
        }
        val tokens = OAuthTokenSet.fromTokenResponse(json, clock()) ?: throw McpAuthException("token_response_malformed")
        lockFor(spec.connectorId).withLock {
            if (!store.saveTokens(spec.connectorId, tokens)) throw McpAuthException("secure_storage_unavailable")
        }
    }

    /**
     * A usable access token. Refresh is serialized per connector because a replayed rotating refresh
     * token revokes the whole grant. [rejected] forces a refresh when the server answered 401 to it.
     */
    suspend fun accessToken(connectorId: String, rejected: String? = null): McpAccessToken =
        lockFor(connectorId).withLock {
            val current = store.tokens(connectorId) ?: return@withLock McpAccessToken.NeedsReauth
            val usable = current.isAccessValid(clock(), REFRESH_SKEW_MS) && current.accessToken != rejected
            if (usable) return@withLock McpAccessToken.Ready(current.accessToken)
            val registration = store.registration(connectorId)
            if (registration == null || !current.canRefresh(clock())) {
                return@withLock if (current.accessToken != rejected && current.isAccessValid(clock())) {
                    McpAccessToken.Ready(current.accessToken)
                } else McpAccessToken.NeedsReauth
            }
            val response = try {
                postForm(
                    registration.tokenEndpoint,
                    listOf(
                        "grant_type" to "refresh_token",
                        "refresh_token" to current.refreshToken!!,
                        "client_id" to registration.clientId,
                        "resource" to registration.resource,
                    ),
                )
            } catch (_: McpAuthException) {
                return@withLock McpAccessToken.Transient
            }
            val json = parse(response.body)
            val error = json?.optString("error").orEmpty()
            if (error == "invalid_grant" || error == "invalid_client" || error == "unauthorized_client") {
                store.clearTokens(connectorId)
                if (error != "invalid_grant") store.clearRegistration(connectorId)
                return@withLock McpAccessToken.NeedsReauth
            }
            val refreshed = json?.takeIf { response.status == 200 && error.isEmpty() }
                ?.let { OAuthTokenSet.fromTokenResponse(it, clock(), previous = current) }
                ?: return@withLock McpAccessToken.Transient
            if (!store.saveTokens(connectorId, refreshed)) return@withLock McpAccessToken.NeedsReauth
            McpAccessToken.Ready(refreshed.accessToken)
        }

    /** Removes the grant and cached tools. The registration is kept for the next sign-in. */
    suspend fun forget(connectorId: String): Boolean = lockFor(connectorId).withLock {
        store.saveToolsJson(connectorId, null)
        store.clearTokens(connectorId)
    }

    private suspend fun getJson(url: String): JSONObject? {
        val response = send("GET", url, mapOf("Accept" to "application/json"), null)
        if (response.status == 429 || response.status >= 500) throw McpAuthException("provider_unavailable", retryable = true)
        return if (response.status == 200) parse(response.body) else null
    }

    private suspend fun postForm(url: String, params: List<Pair<String, String>>): McpHttpResponse = send(
        "POST", url,
        mapOf("Content-Type" to "application/x-www-form-urlencoded", "Accept" to "application/json"),
        form(params),
    )

    private suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): McpHttpResponse =
        try {
            http.exchange(method, url, headers, body) { true }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            throw McpAuthException("network_error", retryable = true)
        }

    private fun parse(body: String): JSONObject? = runCatching { JSONObject(body) }.getOrNull()

    private fun form(params: List<Pair<String, String>>): String =
        params.joinToString("&") { (k, v) -> "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}" }

    private fun onServerHost(spec: McpServerSpec, url: String): Boolean = runCatching {
        val target = URI(url)
        target.scheme == "https" && target.userInfo == null && target.port == -1 &&
            target.host.equals(URI(spec.serverUrl).host, ignoreCase = true)
    }.getOrDefault(false)

    private fun requireServerHost(spec: McpServerSpec, url: String) {
        if (!onServerHost(spec, url)) throw McpAuthException("mcp_discovery_invalid")
    }

    private fun JSONArray?.strings(): Set<String> =
        if (this == null) emptySet() else (0 until length()).map { optString(it) }.filter { it.isNotEmpty() }.toSet()

    private fun lockFor(connectorId: String) = locks.getOrPut(connectorId) { Mutex() }

    private companion object {
        const val REFRESH_SKEW_MS = 5 * 60_000L
        /** Process-wide: two clients must never refresh one grant concurrently. */
        val locks = ConcurrentHashMap<String, Mutex>()
    }
}
