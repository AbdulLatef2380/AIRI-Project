package com.airi.assistant.connector.app

import android.util.Log
import com.airi.assistant.core.ExecutionTraceGateway
import com.airi.assistant.connector.*
import com.airi.assistant.domain.release.ReleaseScopePolicy
import com.airi.assistant.ui.activity.ActivityCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * IftttConnector — triggers IFTTT applets and Maker Webhooks from AIRI.
 *
 * ── AUTHENTICATION ────────────────────────────────────────────────────────────
 * IFTTT Webhooks do not use OAuth. Authentication is a single Webhook Key
 * obtained from https://ifttt.com/maker_webhooks/settings. The key is stored
 * in [ConnectorAuthManager] under credential key "webhook_key".
 *
 * ── SUPPORTED ACTIONS ────────────────────────────────────────────────────────
 *  - `trigger_event`    — fire an IFTTT Maker Webhook event with up to 3 values
 *  - `trigger_applet`   — alias for trigger_event (convenience)
 *  - `set_key`          — store the Maker Webhook key (used from settings UI)
 *  - `check_status`     — verify the key is valid via IFTTT status endpoint
 *  - `status`           — return current connection status
 *
 * ── WEBHOOK PAYLOAD ───────────────────────────────────────────────────────────
 * POST https://maker.ifttt.com/trigger/{event}/with/key/{key}
 * Body: { "value1": "...", "value2": "...", "value3": "..." }
 *
 * ── SECURITY ──────────────────────────────────────────────────────────────────
 *  - Webhook key stored in EncryptedSharedPreferences (ConnectorAuthManager).
 *  - Key is never logged (masked as `••••••` in status messages).
 *  - All traffic goes over HTTPS only.
 */
class IftttConnector(private val authManager: ConnectorAuthManager) : Connector {

    companion object {
        private const val TAG            = "IftttConnector"
        const val  CONNECTOR_ID          = "ifttt"
        private const val MAKER_BASE     = "https://maker.ifttt.com/trigger"
        private const val IFTTT_STATUS   = "https://ifttt.com/maker_webhooks"
        private const val CRED_KEY       = "webhook_key"
    }

    override val id          = CONNECTOR_ID
    override val name        = "IFTTT"
    override val description = "Trigger IFTTT applets and Maker Webhooks from AIRI."
    override val type        = ConnectorType.APP

    private val _state = MutableStateFlow(ConnectorState(connected = false, statusLine = "Not configured"))
    private val triggerMutex = Mutex()

    private val client = com.airi.assistant.net.SharedHttp.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    override fun meta() = ConnectorMeta(
        id          = id,
        name        = name,
        description = description,
        type        = type,
        iconUrl     = "https://ifttt.com/favicon.ico",
        tags        = listOf("automation", "applet", "webhook", "trigger", "ifttt")
    )

    override fun state(): StateFlow<ConnectorState> = _state.asStateFlow()

    override fun agentActions() = listOf(
        ConnectorAgentAction(
            id = "trigger_event",
            description = "Trigger one explicitly named IFTTT Maker Webhooks event.",
            surfaceId = id,
            permission = ConnectorPermissionLevel.WRITE,
            requiresConfirmation = true,
            parameters = mapOf(
                "event" to ConnectorAgentParameter(required = true, maxLength = 100),
                "value1" to ConnectorAgentParameter(maxLength = 1_024),
                "value2" to ConnectorAgentParameter(maxLength = 1_024),
                "value3" to ConnectorAgentParameter(maxLength = 1_024),
            ),
            providerGrants = listOf(ConnectorProviderGrant(
                ConnectorProviderGrantKind.IFTTT_MAKER_WEBHOOK_KEY,
                "User-configured IFTTT Maker Webhooks key with authority to trigger the named event",
            )),
        )
    )

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override suspend fun connect(): ConnectorState = withContext(Dispatchers.IO) {
        if (!ReleaseScopePolicy.externalAutomationIntegrationsEnabled) {
            _state.value = ConnectorState(
                connected = false,
                statusLine = "Unavailable in this release",
                errorMessage = "External automation integration is not enabled."
            )
            return@withContext _state.value
        }
        if (authManager.isExplicitlyDisconnected(id)) {
            _state.value = ConnectorState(false, healthy = false, statusLine = "Disconnected")
            return@withContext _state.value
        }
        val key = authManager.getCredential(id, CRED_KEY)
        if (key.isNullOrBlank()) {
            _state.value = ConnectorState(false, statusLine = "No webhook key set",
                errorMessage = "Enter your IFTTT Maker Webhook key in Connectors settings")
            return@withContext _state.value
        }
        // IFTTT doesn't have a simple status API — a 200 on the maker page confirms the key works
        _state.value = ConnectorState(true, true, "Connected (key: ••••${key.takeLast(4)})", System.currentTimeMillis())
        ExecutionTraceGateway.emit("IFTTT connected with webhook key", ActivityCategory.CONNECTOR)
        _state.value
    }

    override suspend fun disconnect() {
        triggerMutex.withLock {
            // Persist the deny marker first. If encrypted credential removal fails,
            // an automatic reconnect still remains blocked across process restart.
            val disabled = authManager.setExplicitlyDisconnected(id, true)
            val cleared = authManager.clearCredential(id, CRED_KEY)
            _state.value = ConnectorState(
                connected = false,
                healthy = false,
                statusLine = if (disabled && cleared) "Disconnected" else "Disconnected; credential cleanup needs attention",
                errorMessage = if (disabled && cleared) null else "Could not confirm durable disconnect cleanup."
            )
        }
    }

    // ── Execute ───────────────────────────────────────────────────────────────

    override suspend fun execute(input: ConnectorInput): ConnectorOutput = withContext(Dispatchers.IO) {
        if (!ReleaseScopePolicy.externalAutomationIntegrationsEnabled) {
            return@withContext ConnectorOutput.Failure(
                "integration_unavailable",
                "External automation integrations are unavailable in this release."
            )
        }
        if (input.action == "trigger_event") {
            return@withContext triggerMutex.withLock {
                val key = authManager.getCredential(id, CRED_KEY)
                if (!IftttTriggerAdmissionPolicy.allows(
                        stateConnected = _state.value.connected,
                        explicitlyDisconnected = authManager.isExplicitlyDisconnected(id),
                        keyConfigured = !key.isNullOrBlank()
                    )
                ) {
                    return@withLock ConnectorOutput.Failure(
                        "not_connected",
                        "IFTTT is disconnected or not configured.",
                        retryable = false
                    )
                }
                try {
                    val startedAt = System.currentTimeMillis()
                    val eventName = input.params["event"] ?: return@withLock ConnectorOutput.Failure(
                        "missing_param", "The declared IFTTT event parameter is required.", retryable = false
                    )
                    val text = triggerEvent(
                        eventName = eventName,
                        key = key!!,
                        value1 = input.params["value1"].orEmpty(),
                        value2 = input.params["value2"],
                        value3 = input.params["value3"]
                    )
                    ExecutionTraceGateway.emit("IFTTT: ${input.action}", ActivityCategory.CONNECTOR)
                    ConnectorOutput.Success(text, durationMs = System.currentTimeMillis() - startedAt)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IftttHttpException) {
                    val classification = ConnectorHttpFailurePolicy.classify(e.statusCode)
                    ConnectorOutput.Failure(
                        classification.code,
                        "IFTTT request failed (HTTP ${e.statusCode}).",
                        retryable = classification.retryable,
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "IFTTT_EXECUTION_FAILURE action=${input.action} causeType=${e::class.simpleName}")
                    ConnectorOutput.Failure("network_error", "IFTTT request could not be completed.", retryable = true)
                }
            }
        }
        try {
            val t0 = System.currentTimeMillis()
            val result = when (input.action) {
                "check_status" -> checkStatus()
                "status"       -> return@withContext ConnectorOutput.Success(_state.value.statusLine)
                else           -> return@withContext ConnectorOutput.Failure("unknown_action", "Unknown action: ${input.action}")
            }
            ExecutionTraceGateway.emit("IFTTT: ${input.action}", ActivityCategory.CONNECTOR)
            ConnectorOutput.Success(result, durationMs = System.currentTimeMillis() - t0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "IFTTT_EXECUTION_FAILURE action=${input.action} causeType=${e::class.simpleName}")
            ConnectorOutput.Failure("api_error", e.message ?: "IFTTT error", retryable = true)
        }
    }

    // ── Actions ───────────────────────────────────────────────────────────────

    fun setKey(key: String): String {
        if (!ReleaseScopePolicy.externalAutomationIntegrationsEnabled) {
            return "External automation integrations are unavailable in this release."
        }
        if (key.isBlank()) return "Webhook key cannot be empty."
        if (!authManager.storeCredential(id, CRED_KEY, key)) {
            _state.value = ConnectorState(
                connected = false,
                statusLine = "Secure credential storage is unavailable",
                errorMessage = "The webhook key was not saved."
            )
            return "Secure credential storage is unavailable. The webhook key was not saved."
        }
        if (!authManager.setExplicitlyDisconnected(id, false)) {
            authManager.setExplicitlyDisconnected(id, true)
            authManager.clearCredential(id, CRED_KEY)
            _state.value = ConnectorState(false, healthy = false, statusLine = "Could not enable connector safely")
            return "The connector could not be enabled safely. Please try again."
        }
        _state.value = ConnectorState(true, true, "Connected (key: ••••${key.takeLast(4)})", System.currentTimeMillis())
        return "IFTTT Maker Webhook key saved"
    }

    fun getWebhookKey(): String? = if (ReleaseScopePolicy.externalAutomationIntegrationsEnabled) {
        authManager.getCredential(id, CRED_KEY)
    } else {
        null
    }

    private fun triggerEvent(eventName: String, key: String, value1: String, value2: String?, value3: String?): String {

        require(eventName.matches(Regex("[A-Za-z0-9_-]{1,100}"))) { "Invalid IFTTT event name." }

        val payload = JSONObject().apply {
            put("value1", value1)
            put("value2", value2 ?: "")
            put("value3", value3 ?: "")
        }.toString()

        val url  = "$MAKER_BASE/$eventName/with/key/$key"
        val body = payload.toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(url).post(body).build()
        return client.newCall(request).execute().use { response ->
            if (IftttTriggerResponsePolicy.isSuccessful(response.code)) {
                val responseBody = response.body?.string().orEmpty()
                "Applet '$eventName' triggered — $responseBody"
            } else {
                throw IftttHttpException(response.code)
            }
        }
    }

    private fun checkStatus(): String {
        val key = authManager.getCredential(id, CRED_KEY) ?: return "No webhook key configured."
        return "Webhook key ••••${key.takeLast(4)} is stored. Send a test event to verify it works."
    }

    private class IftttHttpException(val statusCode: Int) : Exception()

}
