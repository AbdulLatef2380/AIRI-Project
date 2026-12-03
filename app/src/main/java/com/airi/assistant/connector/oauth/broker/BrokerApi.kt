package com.airi.assistant.connector.oauth.broker

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Sealed (HPKE) result as returned by the Broker. Contains no plaintext credential. */
class BrokerSealedResult(val operationId: String, val sealedB64Url: String, val replay: Boolean) {
    override fun toString() = "BrokerSealedResult(operationId=$operationId, sealed=<redacted>, replay=$replay)"
}

sealed interface BrokerCall<out T> {
    data class Success<T>(val value: T) : BrokerCall<T>
    /**
     * [code] is a closed AIRI/Broker code, never provider text. [ambiguous] is true only when the
     * request may have reached the provider without an answer arriving (e.g. a read timeout): a
     * rotating refresh token may then already be spent server-side.
     */
    data class Failure(val code: String, val retryable: Boolean, val ambiguous: Boolean = false) : BrokerCall<Nothing>
}

/** Transport seam to the Broker (Firebase callable protocol). Implementations must never log bodies. */
interface BrokerApi {
    suspend fun exchange(
        serverProjectId: String, provider: String, operationId: String, connectionId: String, code: String,
        codeVerifier: String?, redirectUri: String, devicePublicKey: String,
    ): BrokerCall<BrokerSealedResult>

    suspend fun refresh(
        serverProjectId: String, provider: String, operationId: String, connectionId: String, refreshToken: String, devicePublicKey: String,
    ): BrokerCall<BrokerSealedResult>

    suspend fun revoke(serverProjectId: String, provider: String, connectionId: String, token: String, tokenTypeHint: String?): BrokerCall<Boolean>

    suspend fun ack(serverProjectId: String, operationId: String, provider: String?, connectionId: String?): BrokerCall<Unit>
}

/** The two independent layers every Broker call must carry. */
interface BrokerCredentialProvider {
    /** Firebase Auth ID token of the signed-in user, or null. */
    suspend fun idToken(): String?
    /** App Check token (Play Integrity); [limitedUse] tokens are single-use for replay protection. */
    suspend fun appCheckToken(limitedUse: Boolean): String?
    /** The signed-in Firebase uid (the Broker binds every operation to it). */
    fun uid(): String?
}

/**
 * Calls the Broker's callable functions over HTTPS using the documented callable wire protocol:
 * POST {base}/{function}, `{"data": {...}}`, Authorization: Bearer <ID token>,
 * X-Firebase-AppCheck: <token>. [baseUrl] is e.g. https://us-central1-<project>.cloudfunctions.net.
 */
class CallableBrokerApi(
    private val baseUrl: String,
    private val credentials: BrokerCredentialProvider,
    private val client: OkHttpClient = com.airi.assistant.net.SharedHttp.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).build(),
) : BrokerApi {

    override suspend fun exchange(
        serverProjectId: String, provider: String, operationId: String, connectionId: String, code: String,
        codeVerifier: String?, redirectUri: String, devicePublicKey: String,
    ) = sealed("brokerExchange", limitedUse = true, data = JSONObject().apply {
        put("serverProjectId", serverProjectId); put("provider", provider); put("operationId", operationId); put("connectionId", connectionId)
        put("code", code); put("redirectUri", redirectUri); put("devicePublicKey", devicePublicKey)
        codeVerifier?.let { put("codeVerifier", it) }
    })

    override suspend fun refresh(
        serverProjectId: String, provider: String, operationId: String, connectionId: String, refreshToken: String, devicePublicKey: String,
    ) = sealed("brokerRefresh", limitedUse = true, data = JSONObject().apply {
        put("serverProjectId", serverProjectId); put("provider", provider); put("operationId", operationId); put("connectionId", connectionId)
        put("refreshToken", refreshToken); put("devicePublicKey", devicePublicKey)
    })

    override suspend fun revoke(serverProjectId: String, provider: String, connectionId: String, token: String, tokenTypeHint: String?): BrokerCall<Boolean> =
        call("brokerRevoke", limitedUse = false, data = JSONObject().apply {
            put("serverProjectId", serverProjectId); put("provider", provider); put("connectionId", connectionId); put("token", token); tokenTypeHint?.let { put("tokenTypeHint", it) }
        }).let { r ->
            when (r) {
                is Raw.Ok -> BrokerCall.Success(r.json.optBoolean("revoked", false))
                is Raw.Fail -> r.failure
            }
        }

    override suspend fun ack(serverProjectId: String, operationId: String, provider: String?, connectionId: String?): BrokerCall<Unit> =
        call("brokerAck", limitedUse = false, data = JSONObject().apply { put("serverProjectId", serverProjectId); put("operationId", operationId); provider?.let { put("provider", it) }; connectionId?.let { put("connectionId", it) } }).let { r ->
            when (r) { is Raw.Ok -> BrokerCall.Success(Unit); is Raw.Fail -> r.failure }
        }

    private suspend fun sealed(fn: String, limitedUse: Boolean, data: JSONObject): BrokerCall<BrokerSealedResult> =
        when (val r = call(fn, limitedUse, data)) {
            is Raw.Fail -> r.failure
            is Raw.Ok -> {
                val sealed = r.json.optString("sealed")
                val op = r.json.optString("operationId")
                if (sealed.isBlank() || op.isBlank()) BrokerCall.Failure("broker_response_malformed", retryable = false)
                else BrokerCall.Success(BrokerSealedResult(op, sealed, r.json.optBoolean("replay", false)))
            }
        }

    private sealed interface Raw {
        class Ok(val json: JSONObject) : Raw
        class Fail(val failure: BrokerCall.Failure) : Raw
    }

    private suspend fun call(fn: String, limitedUse: Boolean, data: JSONObject): Raw = withContext(Dispatchers.IO) {
        val idToken = runCatching { credentials.idToken() }.getOrNull()
            ?: return@withContext Raw.Fail(BrokerCall.Failure("sign_in_required", retryable = false))
        val appCheck = runCatching { credentials.appCheckToken(limitedUse) }.getOrNull()
            ?: return@withContext Raw.Fail(BrokerCall.Failure("app_check_unavailable", retryable = true))
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/" + fn)
            .header("Authorization", "Bearer $idToken")
            .header("X-Firebase-AppCheck", appCheck)
            .post(JSONObject().put("data", data).toString().toRequestBody("application/json".toMediaType()))
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                when {
                    response.code == 401 || response.code == 403 ->
                        Raw.Fail(BrokerCall.Failure("broker_auth_rejected", retryable = false))
                    response.code == 429 || response.code >= 500 ->
                        Raw.Fail(BrokerCall.Failure("broker_unavailable", retryable = true, ambiguous = response.code >= 500))
                    !response.isSuccessful -> Raw.Fail(BrokerCall.Failure("broker_request_rejected", retryable = false))
                    else -> {
                        val result = runCatching { JSONObject(text).getJSONObject("result") }.getOrNull()
                            ?: return@use Raw.Fail(BrokerCall.Failure("broker_response_malformed", retryable = false))
                        if (result.optBoolean("ok", false)) Raw.Ok(result)
                        else Raw.Fail(
                            BrokerCall.Failure(
                                code = result.optString("code").takeIf { SAFE_CODE.matches(it) } ?: "broker_error",
                                retryable = result.optBoolean("retryable", false),
                            ),
                        )
                    }
                }
            }
        } catch (e: UnknownHostException) {
            Raw.Fail(BrokerCall.Failure("network_error", retryable = true))        // never left the device
        } catch (e: ConnectException) {
            Raw.Fail(BrokerCall.Failure("network_error", retryable = true))
        } catch (e: IOException) {
            Raw.Fail(BrokerCall.Failure("network_error", retryable = true, ambiguous = true)) // request may have been served
        }
    }

    private companion object {
        val SAFE_CODE = Regex("^[a-z0-9_]{1,40}$")
    }
}
