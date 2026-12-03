package com.airi.assistant.connector.oauth.broker

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Sealed (HPKE) result as returned by the Broker. Contains no plaintext credential. */
class BrokerSealedResult(val operationId: String, val sealedB64Url: String, val replay: Boolean) {
    override fun toString() = "BrokerSealedResult(operationId=$operationId, sealed=<redacted>, replay=$replay)"
}

/** Metadata returned by Connection Manager; credentials are deliberately absent. */
data class BrokerConnectionSnapshot(
    val connectionId: String,
    val provider: String,
    val state: String,
    val connectionClass: String?,
    val ownerUid: String?,
    val grantedScopes: Set<String>,
    val version: Long?,
)

/** Result of a refresh mutation; refresh never returns a snapshot or plaintext credential. */
data class BrokerRefreshResult(
    val ok: Boolean,
    val refreshed: Boolean,
    val state: String,
    val requiresHealthCheck: Boolean,
)

sealed interface BrokerCall<out T> {
    data class Success<T>(val value: T) : BrokerCall<T>
    /** [code] is a closed AIRI/Broker code, never provider text. */
    data class Failure(val code: String, val retryable: Boolean, val ambiguous: Boolean = false) : BrokerCall<Nothing>
}

/** Transport seam to the Broker (Firebase callable protocol). Implementations must never log bodies. */
interface BrokerApi {
    /** Legacy seams remain available for JVM fakes; production uses project-scoped methods. */
    suspend fun exchange(provider: String, operationId: String, connectionId: String, code: String, codeVerifier: String?, redirectUri: String, devicePublicKey: String): BrokerCall<BrokerSealedResult> = unsupported()
    suspend fun refresh(provider: String, operationId: String, connectionId: String, refreshToken: String, devicePublicKey: String): BrokerCall<BrokerSealedResult> = unsupported()
    suspend fun revoke(provider: String, token: String, tokenTypeHint: String?): BrokerCall<Boolean> = unsupported()
    suspend fun ack(operationId: String): BrokerCall<Unit> = unsupported()

    suspend fun exchange(serverProjectId: String, provider: String, operationId: String, connectionId: String, code: String, codeVerifier: String?, redirectUri: String, devicePublicKey: String): BrokerCall<BrokerSealedResult> =
        exchange(provider, operationId, connectionId, code, codeVerifier, redirectUri, devicePublicKey)
    suspend fun refresh(serverProjectId: String, provider: String, operationId: String, connectionId: String, refreshToken: String, devicePublicKey: String): BrokerCall<BrokerSealedResult> =
        refresh(provider, operationId, connectionId, refreshToken, devicePublicKey)
    suspend fun revoke(serverProjectId: String, provider: String, connectionId: String, token: String, tokenTypeHint: String?): BrokerCall<Boolean> =
        revoke(provider, token, tokenTypeHint)
    suspend fun ack(serverProjectId: String, operationId: String, provider: String?, connectionId: String?): BrokerCall<Unit> =
        ack(operationId)

    /** New unified surface. Defaults preserve source compatibility for deterministic test fakes. */
    suspend fun connectionBeginAuthorization(serverProjectId: String, provider: String, connectionId: String, requestedScopes: Set<String>, mode: String, connectionClass: String? = null, sharingPolicy: ConnectionSharingPolicy? = null): BrokerCall<ConnectionAuthorizationSession> = unsupported()
    suspend fun connectionCompleteAuthorization(serverProjectId: String, provider: String, connectionId: String, sessionId: String, grantedScopes: Set<String>, callback: ConnectionAuthorizationCallback = ConnectionAuthorizationCallback()): BrokerCall<BrokerConnectionSnapshot> = unsupported()
    suspend fun connectionStatus(serverProjectId: String, provider: String, connectionId: String): BrokerCall<BrokerConnectionSnapshot> = unsupported()
    suspend fun connectionHealth(serverProjectId: String, provider: String, connectionId: String, force: Boolean): BrokerCall<BrokerConnectionSnapshot> = unsupported()
    suspend fun connectionRefresh(serverProjectId: String, provider: String, connectionId: String, force: Boolean, credential: String?): BrokerCall<BrokerRefreshResult> = unsupported()
    suspend fun connectionAccessToken(serverProjectId: String, provider: String, connectionId: String, operationId: String, devicePublicKey: String, requiredScopes: Set<String>, credential: String? = null): BrokerCall<BrokerSealedResult> = unsupported()
    suspend fun connectionList(serverProjectId: String, provider: String? = null, connectionId: String? = null): BrokerCall<List<BrokerConnectionSnapshot>> = unsupported()
    suspend fun connectionRevoke(serverProjectId: String, provider: String, connectionId: String): BrokerCall<ConnectionMutationResult> = unsupported()

    private fun <T> unsupported(): BrokerCall<T> = BrokerCall.Failure("not_implemented", retryable = false)
}

interface BrokerCredentialProvider {
    suspend fun idToken(): String?
    suspend fun appCheckToken(limitedUse: Boolean): String?
    fun uid(): String?
}

/** HTTPS Firebase callable client. Secrets only occur in request bodies and are never logged. */
class CallableBrokerApi(
    private val baseUrl: String,
    private val credentials: BrokerCredentialProvider,
    private val client: OkHttpClient = com.airi.assistant.net.SharedHttp.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).build(),
) : BrokerApi {
    override suspend fun exchange(serverProjectId: String, provider: String, operationId: String, connectionId: String, code: String, codeVerifier: String?, redirectUri: String, devicePublicKey: String) = sealed("brokerExchange", true, JSONObject().apply { put("serverProjectId", serverProjectId); put("provider", provider); put("operationId", operationId); put("connectionId", connectionId); put("code", code); put("redirectUri", redirectUri); put("devicePublicKey", devicePublicKey); codeVerifier?.let { put("codeVerifier", it) } })
    override suspend fun refresh(serverProjectId: String, provider: String, operationId: String, connectionId: String, refreshToken: String, devicePublicKey: String) = sealed("brokerRefresh", true, JSONObject().apply { put("serverProjectId", serverProjectId); put("provider", provider); put("operationId", operationId); put("connectionId", connectionId); put("refreshToken", refreshToken); put("devicePublicKey", devicePublicKey) })
    override suspend fun revoke(serverProjectId: String, provider: String, connectionId: String, token: String, tokenTypeHint: String?): BrokerCall<Boolean> = when (val r = call("brokerRevoke", false, JSONObject().apply { put("serverProjectId", serverProjectId); put("provider", provider); put("connectionId", connectionId); put("token", token); tokenTypeHint?.let { put("tokenTypeHint", it) } })) { is Raw.Ok -> BrokerCall.Success((r.value as? JSONObject)?.optBoolean("revoked", false) ?: false); is Raw.Fail -> r.failure }
    override suspend fun ack(serverProjectId: String, operationId: String, provider: String?, connectionId: String?): BrokerCall<Unit> = when (val r = call("brokerAck", false, JSONObject().apply { put("serverProjectId", serverProjectId); put("operationId", operationId); provider?.let { put("provider", it) }; connectionId?.let { put("connectionId", it) } })) { is Raw.Ok -> BrokerCall.Success(Unit); is Raw.Fail -> r.failure }

    override suspend fun connectionBeginAuthorization(serverProjectId: String, provider: String, connectionId: String, requestedScopes: Set<String>, mode: String, connectionClass: String?, sharingPolicy: ConnectionSharingPolicy?): BrokerCall<ConnectionAuthorizationSession> = when (val r = call("connectionBeginAuthorization", false, common(serverProjectId, provider, connectionId).apply {
        put("requestedScopes", JSONArray(requestedScopes.sorted())); put("mode", mode)
        connectionClass?.let { put("connectionClass", it) }
        sharingPolicy?.let { policy -> put("sharingPolicy", JSONObject().put("roles", JSONArray(policy.roles.sorted())).put("scopes", JSONArray(policy.scopes.sorted()))) }
    })) { is Raw.Fail -> r.failure; is Raw.Ok -> (r.value as? JSONObject)?.toAuthorizationSession()?.let { BrokerCall.Success(it) } ?: BrokerCall.Failure("broker_response_malformed", false) }

    override suspend fun connectionCompleteAuthorization(serverProjectId: String, provider: String, connectionId: String, sessionId: String, grantedScopes: Set<String>, callback: ConnectionAuthorizationCallback): BrokerCall<BrokerConnectionSnapshot> = when (val r = call("connectionCompleteAuthorization", false, common(serverProjectId, provider, connectionId).apply {
        put("sessionId", sessionId); put("grantedScopes", JSONArray(grantedScopes.sorted()))
        val callbackJson = JSONObject()
        callback.credential?.let { callbackJson.put("credential", it) }
        callback.authorizationCode?.let { callbackJson.put("authorizationCode", it) }
        callback.redirectUri?.let { callbackJson.put("redirectUri", it) }
        callback.providerSubject?.let { callbackJson.put("providerSubject", it) }
        callback.providerTenant?.let { callbackJson.put("providerTenant", it) }
        callback.providerResourceId?.let { callbackJson.put("providerResourceId", it) }
        put("callback", callbackJson)
    })) { is Raw.Fail -> r.failure; is Raw.Ok -> (r.value as? JSONObject)?.toSnapshot()?.let { BrokerCall.Success(it) } ?: BrokerCall.Failure("broker_response_malformed", false) }

    override suspend fun connectionStatus(serverProjectId: String, provider: String, connectionId: String) = snapshot("connectionStatus", common(serverProjectId, provider, connectionId))
    override suspend fun connectionHealth(serverProjectId: String, provider: String, connectionId: String, force: Boolean) = snapshot("connectionHealth", common(serverProjectId, provider, connectionId).put("force", force))
    override suspend fun connectionRefresh(serverProjectId: String, provider: String, connectionId: String, force: Boolean, credential: String?): BrokerCall<BrokerRefreshResult> = when (val r = call("connectionRefresh", true, common(serverProjectId, provider, connectionId).put("force", force).apply { credential?.let { put("credential", it) } })) {
        is Raw.Fail -> r.failure
        is Raw.Ok -> (r.value as? JSONObject)?.toRefreshResult()?.let { BrokerCall.Success(it) }
            ?: BrokerCall.Failure("broker_response_malformed", false)
    }
    override suspend fun connectionAccessToken(serverProjectId: String, provider: String, connectionId: String, operationId: String, devicePublicKey: String, requiredScopes: Set<String>, credential: String?) = sealed("connectionAccessToken", true, common(serverProjectId, provider, connectionId).apply { put("operationId", operationId); put("devicePublicKey", devicePublicKey); put("requiredScopes", JSONArray(requiredScopes.sorted())); credential?.let { put("credential", it) } })
    override suspend fun connectionList(serverProjectId: String, provider: String?, connectionId: String?): BrokerCall<List<BrokerConnectionSnapshot>> = when (val r = call("connectionList", false, JSONObject().apply { put("serverProjectId", serverProjectId); provider?.let { put("provider", it) }; connectionId?.let { put("connectionId", it) } })) { is Raw.Fail -> r.failure; is Raw.Ok -> (r.value as? JSONArray)?.let { BrokerCall.Success(it.toSnapshots()) } ?: BrokerCall.Failure("broker_response_malformed", false) }
    override suspend fun connectionRevoke(serverProjectId: String, provider: String, connectionId: String): BrokerCall<ConnectionMutationResult> = when (val r = call("connectionRevoke", false, common(serverProjectId, provider, connectionId))) {
        is Raw.Fail -> r.failure
        is Raw.Ok -> (r.value as? JSONObject)?.let {
            val state = it.optString("state").takeIf(String::isNotBlank)
            if (state != null) BrokerCall.Success(ConnectionMutationResult(state, it.optBoolean("alreadyDisconnected", false)))
            else BrokerCall.Failure("broker_response_malformed", false)
        } ?: BrokerCall.Failure("broker_response_malformed", false)
    }

    private fun common(project: String, provider: String, connection: String) = JSONObject().apply { put("serverProjectId", project); put("provider", provider); put("connectionId", connection) }
    private suspend fun snapshot(fn: String, data: JSONObject): BrokerCall<BrokerConnectionSnapshot> = when (val r = call(fn, false, data)) { is Raw.Fail -> r.failure; is Raw.Ok -> (r.value as? JSONObject)?.toSnapshot()?.let { BrokerCall.Success(it) } ?: BrokerCall.Failure("broker_response_malformed", false) }
    private suspend fun sealed(fn: String, limitedUse: Boolean, data: JSONObject): BrokerCall<BrokerSealedResult> = when (val r = call(fn, limitedUse, data)) { is Raw.Fail -> r.failure; is Raw.Ok -> { val j = r.value as? JSONObject; val s = j?.optString("sealed").orEmpty(); val op = j?.optString("operationId").orEmpty(); if (s.isBlank() || op.isBlank()) BrokerCall.Failure("broker_response_malformed", false) else BrokerCall.Success(BrokerSealedResult(op, s, j?.optBoolean("replay", false) ?: false)) } }

    private sealed interface Raw { data class Ok(val value: Any) : Raw; data class Fail(val failure: BrokerCall.Failure) : Raw }
    private suspend fun call(fn: String, limitedUse: Boolean, data: JSONObject): Raw = withContext(Dispatchers.IO) {
        val idToken = runCatching { credentials.idToken() }.getOrNull() ?: return@withContext Raw.Fail(BrokerCall.Failure("sign_in_required", false))
        val appCheck = runCatching { credentials.appCheckToken(limitedUse) }.getOrNull() ?: return@withContext Raw.Fail(BrokerCall.Failure("app_check_unavailable", true))
        val request = Request.Builder().url(baseUrl.trimEnd('/') + "/" + fn).header("Authorization", "Bearer $idToken").header("X-Firebase-AppCheck", appCheck).post(JSONObject().put("data", data).toString().toRequestBody("application/json".toMediaType())).build()
        try { client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            when { response.code == 401 || response.code == 403 -> Raw.Fail(BrokerCall.Failure("broker_auth_rejected", false)); response.code == 429 || response.code >= 500 -> Raw.Fail(BrokerCall.Failure("broker_unavailable", true, response.code >= 500)); !response.isSuccessful -> Raw.Fail(BrokerCall.Failure("broker_request_rejected", false)); else -> {
                val result = runCatching { JSONObject(text).get("result") }.getOrNull() ?: return@use Raw.Fail(BrokerCall.Failure("broker_response_malformed", false))
                when (result) {
                    is JSONArray -> Raw.Ok(result)
                    is JSONObject -> if (result.has("ok") && !result.optBoolean("ok", false)) {
                        Raw.Fail(BrokerCall.Failure(
                            result.optString("code").takeIf { SAFE_CODE.matches(it) } ?: "broker_error",
                            result.optBoolean("retryable", false),
                        ))
                    } else Raw.Ok(result)
                    else -> Raw.Fail(BrokerCall.Failure("broker_response_malformed", false))
                }
            } }
        } } catch (_: UnknownHostException) { Raw.Fail(BrokerCall.Failure("network_error", true)) } catch (_: ConnectException) { Raw.Fail(BrokerCall.Failure("network_error", true)) } catch (_: IOException) { Raw.Fail(BrokerCall.Failure("network_error", true, true)) }
    }
    private companion object { val SAFE_CODE = Regex("^[a-z0-9_]{1,40}$") }
}

private fun JSONObject.toSnapshot(): BrokerConnectionSnapshot? = runCatching {
    val id = optString("connectionId").takeIf { it.isNotBlank() } ?: return null
    val provider = optString("providerId", optString("provider")).takeIf { it.isNotBlank() } ?: return null
    val state = optString("state").takeIf { it.isNotBlank() } ?: return null
    val scopes = optJSONArray("grantedScopes")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { value -> value.isNotBlank() } }.toSet() } ?: emptySet()
    BrokerConnectionSnapshot(id, provider, state, optString("connectionClass").takeIf { it.isNotBlank() }, optString("ownerUid").takeIf { it.isNotBlank() }, scopes, if (has("version")) optLong("version") else null)
}.getOrNull()
private fun JSONObject.toRefreshResult(): BrokerRefreshResult? = runCatching {
    val state = optString("state").takeIf { it.isNotBlank() } ?: return null
    BrokerRefreshResult(
        ok = optBoolean("ok", false),
        refreshed = optBoolean("refreshed", false),
        state = state,
        requiresHealthCheck = optBoolean("requiresHealthCheck", false),
    )
}.getOrNull()
private fun JSONArray.toSnapshots() = (0 until length()).mapNotNull { optJSONObject(it)?.toSnapshot() }
private fun JSONObject.toAuthorizationSession(): ConnectionAuthorizationSession? = runCatching {
    val sessionId = optString("sessionId").takeIf { it.isNotBlank() } ?: return null
    val provider = optString("providerId", optString("provider")).takeIf { it.isNotBlank() } ?: return null
    val scopes = optJSONArray("requestedScopes")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }.toSet() } ?: emptySet()
    ConnectionAuthorizationSession(sessionId, provider, scopes)
}.getOrNull()
