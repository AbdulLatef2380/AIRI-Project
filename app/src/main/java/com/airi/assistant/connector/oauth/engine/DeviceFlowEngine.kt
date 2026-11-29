package com.airi.assistant.connector.oauth.engine

import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.IOException

/** Provider description as data: adding a device-flow provider is a config line, not code. */
data class DeviceFlowProviderConfig(
    val providerId: String,
    val clientId: String,
    val deviceCodeUrl: String,
    val tokenUrl: String,
    /** Space-joined request scopes. Empty for providers that derive permissions elsewhere (GitHub App). */
    val scopes: Set<String> = emptySet(),
)

/** What the user must see. [deviceCode] never leaves the engine's caller chain and is redacted in toString. */
class DeviceAuthorization(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresAtMs: Long,
    val intervalSeconds: Int,
) {
    override fun toString(): String =
        "DeviceAuthorization(deviceCode=<redacted>, userCode=<redacted>, verificationUri=$verificationUri, expiresAtMs=$expiresAtMs, intervalSeconds=$intervalSeconds)"
}

enum class DeviceFlowFailure(val retryable: Boolean) {
    NETWORK_ERROR(true),
    RATE_LIMITED(true),
    PROVIDER_UNAVAILABLE(true),
    EXPIRED(false),
    ACCESS_DENIED(false),
    DEVICE_FLOW_DISABLED(false),
    INVALID_CLIENT(false),
    PROVIDER_ERROR(false),
    MALFORMED_RESPONSE(false),
}

sealed interface DeviceFlowResult<out T> {
    data class Success<T>(val value: T) : DeviceFlowResult<T>
    data class Failure(val reason: DeviceFlowFailure, val httpStatus: Int? = null) : DeviceFlowResult<Nothing>
}

/**
 * RFC 8628 device authorization client. Cancellation is cooperative: cancelling the calling
 * coroutine ends polling and [kotlinx.coroutines.CancellationException] propagates.
 * It never logs and never puts provider bodies into failures.
 */
class DeviceFlowEngine(
    private val transport: OAuthHttpTransport,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun begin(config: DeviceFlowProviderConfig): DeviceFlowResult<DeviceAuthorization> {
        val form = buildMap {
            put("client_id", config.clientId)
            if (config.scopes.isNotEmpty()) put("scope", config.scopes.sorted().joinToString(" "))
        }
        val response = try {
            transport.postForm(config.deviceCodeUrl, form)
        } catch (_: IOException) {
            return DeviceFlowResult.Failure(DeviceFlowFailure.NETWORK_ERROR)
        }
        val json = parse(response.body)
        json?.optString("error")?.takeIf { it.isNotEmpty() }?.let {
            return DeviceFlowResult.Failure(mapError(it), response.status)
        }
        if (response.status != 200) return DeviceFlowResult.Failure(mapStatus(response.status), response.status)
        json ?: return DeviceFlowResult.Failure(DeviceFlowFailure.MALFORMED_RESPONSE, response.status)
        val deviceCode = json.optString("device_code")
        val userCode = json.optString("user_code")
        // RFC 8628 names the field verification_uri; some providers send verification_url.
        val uri = json.optString("verification_uri").ifEmpty { json.optString("verification_url") }
        val expiresIn = json.optLong("expires_in", 0L)
        if (deviceCode.isEmpty() || userCode.isEmpty() || uri.isEmpty() || expiresIn <= 0L || !uri.startsWith("https://")) {
            return DeviceFlowResult.Failure(DeviceFlowFailure.MALFORMED_RESPONSE, response.status)
        }
        val interval = json.optInt("interval", DEFAULT_INTERVAL_S).coerceAtLeast(1)
        return DeviceFlowResult.Success(
            DeviceAuthorization(deviceCode, userCode, uri, clock() + expiresIn * 1000, interval),
        )
    }

    /** Polls until the user decides, the code expires, or a terminal provider error occurs. */
    suspend fun awaitToken(
        config: DeviceFlowProviderConfig,
        authorization: DeviceAuthorization,
    ): DeviceFlowResult<OAuthTokenSet> {
        var intervalMs = authorization.intervalSeconds * 1000L
        var consecutiveNetworkErrors = 0
        while (true) {
            // Provider rule: never poll faster than the interval, including the first poll.
            if (clock() + intervalMs >= authorization.expiresAtMs) {
                return DeviceFlowResult.Failure(DeviceFlowFailure.EXPIRED)
            }
            sleep(intervalMs)
            val response = try {
                transport.postForm(
                    config.tokenUrl,
                    mapOf(
                        "client_id" to config.clientId,
                        "device_code" to authorization.deviceCode,
                        "grant_type" to DEVICE_GRANT,
                    ),
                )
            } catch (_: IOException) {
                if (++consecutiveNetworkErrors >= MAX_CONSECUTIVE_NETWORK_ERRORS) {
                    return DeviceFlowResult.Failure(DeviceFlowFailure.NETWORK_ERROR)
                }
                continue
            }
            consecutiveNetworkErrors = 0
            val json = parse(response.body)
            val error = json?.optString("error").orEmpty()
            when (error) {
                "" -> Unit
                "authorization_pending" -> continue
                "slow_down" -> {
                    // RFC 8628 §3.5: add 5 seconds; honour a larger provider-sent interval.
                    val sent = json?.optInt("interval", 0) ?: 0
                    intervalMs = maxOf(intervalMs + SLOW_DOWN_STEP_MS, sent * 1000L)
                    continue
                }
                else -> return DeviceFlowResult.Failure(mapError(error), response.status)
            }
            if (response.status != 200) {
                return DeviceFlowResult.Failure(mapStatus(response.status), response.status)
            }
            val tokens = json?.let { OAuthTokenSet.fromTokenResponse(it, clock()) }
                ?: return DeviceFlowResult.Failure(DeviceFlowFailure.MALFORMED_RESPONSE, response.status)
            return DeviceFlowResult.Success(tokens)
        }
    }

    private fun parse(body: String): JSONObject? = runCatching { JSONObject(body) }.getOrNull()

    private fun mapError(code: String): DeviceFlowFailure = when (code) {
        "expired_token" -> DeviceFlowFailure.EXPIRED
        "access_denied" -> DeviceFlowFailure.ACCESS_DENIED
        "device_flow_disabled" -> DeviceFlowFailure.DEVICE_FLOW_DISABLED
        "incorrect_client_credentials", "invalid_client", "unauthorized_client" -> DeviceFlowFailure.INVALID_CLIENT
        else -> DeviceFlowFailure.PROVIDER_ERROR
    }

    private fun mapStatus(status: Int): DeviceFlowFailure = when (status) {
        429 -> DeviceFlowFailure.RATE_LIMITED
        in 500..599 -> DeviceFlowFailure.PROVIDER_UNAVAILABLE
        else -> DeviceFlowFailure.PROVIDER_ERROR
    }

    companion object {
        const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
        const val DEFAULT_INTERVAL_S = 5
        private const val SLOW_DOWN_STEP_MS = 5_000L
        private const val MAX_CONSECUTIVE_NETWORK_ERRORS = 3
    }
}
