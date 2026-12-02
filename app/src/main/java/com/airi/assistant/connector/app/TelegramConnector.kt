package com.airi.assistant.connector.app

import android.util.Log
import com.airi.assistant.core.ExecutionTraceGateway
import com.airi.assistant.auth.SecureStorage
import com.airi.assistant.connector.*
import com.airi.assistant.ui.activity.ActivityCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * First-class Telegram Bot connector.
 *
 * Replaces [com.airi.assistant.connector.legacy.IntegrationConnectorAdapter] for Telegram.
 * The adapter only handled "status" queries; this connector exposes real bot API actions:
 *
 *   - send_message  : POST /sendMessage
 *   - get_updates   : GET  /getUpdates (last 10 messages)
 *   - get_chat_info : GET  /getChat
 *   - status        : returns current bot connection state
 *
 * Token storage: SecureStorage.saveTelegramToken / getTelegramToken
 * (uses the same slot as the existing Integrations flow — no migration needed)
 *
 * B-20 FIX: Was an IntegrationConnectorAdapter returning "Connected"/"Not connected"
 * for every execute() call. Now returns real Telegram API responses.
 */
class TelegramConnector(private val secureStorage: SecureStorage) : Connector {

    private val TAG = "TelegramConnector"
    private val API = "https://api.telegram.org/bot"

    override val id          = "telegram"
    override val name        = "Telegram"
    override val description = "Send messages and read updates via a Telegram Bot."
    override val type        = ConnectorType.APP

    private val _state = MutableStateFlow(
        ConnectorState(connected = false, statusLine = "Not connected")
    )
    override fun meta() = ConnectorMeta(
        id          = id,
        name        = name,
        description = description,
        type        = type,
        iconUrl     = null,
        tags        = listOf("telegram", "messaging", "bot", "chat")
    )
    override fun agentActions() = listOf(
        ConnectorAgentAction("get_updates", "Read recent Telegram bot updates.", providerGrants = listOf(ConnectorProviderGrant(
            ConnectorProviderGrantKind.TELEGRAM_BOT_TOKEN_CAPABILITY,
            "A valid bot token and updates delivered to the bot; Telegram polling (getUpdates) is mutually exclusive with webhooks.",
        )), parameters = mapOf(
            "limit" to ConnectorAgentParameter(type = "int", description = "Number of updates, 1-100", minInt = 1, maxInt = 100)
        )),
        ConnectorAgentAction("get_chat_info", "Read metadata for a Telegram chat.", providerGrants = listOf(ConnectorProviderGrant(
            ConnectorProviderGrantKind.TELEGRAM_BOT_TOKEN_CAPABILITY,
            "A valid bot token and the bot's access to the requested chat.",
        )), parameters = mapOf(
            "chat_id" to ConnectorAgentParameter(description = "Telegram chat identifier", required = true, maxLength = 128)
        )),
        ConnectorAgentAction(
            id = "send_message",
            description = "Send a Telegram message only after a separate typed user approval.",
            permission = ConnectorPermissionLevel.WRITE,
            supportsApprovedContinuation = true,
            parameters = mapOf(
                "chat_id" to ConnectorAgentParameter(description = "Telegram chat identifier", required = true, maxLength = 128),
                "text" to ConnectorAgentParameter(description = "Message text", required = true, maxLength = 4_096),
            ),
            providerGrants = listOf(ConnectorProviderGrant(
                ConnectorProviderGrantKind.TELEGRAM_BOT_TOKEN_CAPABILITY,
                "A valid bot token and the bot's access to the requested chat.",
            )),
        ),
        ConnectorAgentAction("status", "Return the current Telegram connection status.", providerGrants = listOf(ConnectorProviderGrant(
            ConnectorProviderGrantKind.TELEGRAM_BOT_TOKEN_CAPABILITY,
            "A valid Telegram Bot API token.",
        ))),
    )
    override fun state(): StateFlow<ConnectorState> = _state.asStateFlow()

    private val http = com.airi.assistant.net.SharedHttp.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    override suspend fun connect(): ConnectorState = withContext(Dispatchers.IO) {
        val token = secureStorage.getTelegramToken()
        if (token.isNullOrBlank()) {
            _state.value = ConnectorState(
                connected   = false,
                statusLine  = "No bot token",
                errorMessage = "Set a Telegram Bot token in Integrations settings"
            )
            return@withContext _state.value
        }
        return@withContext try {
            val me = get(token, "getMe")
            val result   = me.optJSONObject("result")
            val username = result?.optString("username", "") ?: ""
            val display  = if (username.isNotBlank()) "@$username" else "Bot"
            _state.value = ConnectorState(
                connected   = true,
                statusLine  = "Connected as $display",
                lastUpdatedMs = System.currentTimeMillis()
            )
            ExecutionTraceGateway.emit("Telegram connected as $display", ActivityCategory.CONNECTOR)
            Log.i(TAG, "AIRI TELEGRAM_CONNECTED bot=$display")
            _state.value
        } catch (e: Exception) {
            Log.w(TAG, "Telegram connect failed: ${e::class.simpleName}")
            _state.value = ConnectorState(
                connected    = false,
                statusLine   = "Connection failed",
                errorMessage = if (e is TelegramApiException) "Telegram authorization failed" else "Telegram provider unavailable"
            )
            _state.value
        }
    }

    override suspend fun disconnect() {
        secureStorage.clearTelegramToken()
        secureStorage.saveTelegramConnected(false)
        _state.value = ConnectorState(connected = false, statusLine = "Disconnected")
    }

    override suspend fun execute(input: ConnectorInput): ConnectorOutput =
        withContext(Dispatchers.IO) {
        if (!_state.value.connected) {
            return@withContext ConnectorOutput.Failure("not_connected", "Telegram is disconnected. Connect before executing an action.")
        }
        val token = secureStorage.getTelegramToken()
            ?: return@withContext ConnectorOutput.Failure(
                "not_connected", "Telegram bot token not configured. Connect in Integrations."
            )
        val t0 = System.currentTimeMillis()
        return@withContext try {
            val result = when (input.action) {
                "send_message" -> {
                    val chatId = input.params["chat_id"]
                        ?: return@withContext ConnectorOutput.Failure("missing_param",
                            "send_message requires chat_id param. Example: chat_id=123456789")
                    val text = input.params["text"]
                        ?: return@withContext ConnectorOutput.Failure("missing_param", "send_message requires message text")
                    sendMessage(token, chatId, text)
                }
                "get_updates" -> {
                    val limit = (input.params["limit"]?.toIntOrNull() ?: 10).coerceIn(1, 100)
                    getUpdates(token, limit)
                }
                "get_chat_info" -> {
                    val chatId = input.params["chat_id"]
                        ?: return@withContext ConnectorOutput.Failure("missing_param",
                            "get_chat_info requires chat_id param")
                    getChatInfo(token, chatId)
                }
                "status" -> _state.value.statusLine
                else -> return@withContext ConnectorOutput.Failure(
                    "unknown_action",
                    "Unknown action '${input.action}'. Available: send_message, get_updates, get_chat_info, status"
                )
            }
            ExecutionTraceGateway.emit("Telegram: ${input.action}", ActivityCategory.CONNECTOR)
            ConnectorOutput.Success(result, durationMs = System.currentTimeMillis() - t0)
        } catch (e: Exception) {
            Log.e(TAG, "Telegram execute failed", e)
            if (e is TelegramApiException) {
                val classification = ConnectorHttpFailurePolicy.classifyTelegram(e.statusCode, e.providerDescription)
                ConnectorOutput.Failure(
                    classification.code,
                    "Telegram request failed (HTTP ${e.statusCode}).",
                    retryable = classification.retryable,
                )
            } else {
                ConnectorOutput.Failure("network_error", "Telegram request could not be completed.", retryable = true)
            }
        }
    }

    // ── API helpers ──────────────────────────────────────────────────────────

    private fun sendMessage(token: String, chatId: String, text: String): String {
        val payload = JSONObject().apply {
            put("chat_id",    chatId)
            put("text",       text)
        }.toString()
        val body    = payload.toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("$API$token/sendMessage")
            .post(body)
            .header("Content-Type", "application/json")
            .build()
        val json = http.newCall(request).execute().use { resp ->
            val payload = JSONObject(resp.body?.string() ?: "{}")
            if (!resp.isSuccessful || !payload.optBoolean("ok", false)) {
                throw TelegramApiException(resp.code, payload.optString("description", "Telegram request failed"))
            }
            payload
        }
        val msgId = json.optJSONObject("result")?.optInt("message_id") ?: 0
        return "Message sent to chat $chatId (message_id: $msgId)"
    }

    private fun getUpdates(token: String, limit: Int): String {
        val json = get(token, "getUpdates?limit=${limit.coerceIn(1, 100)}&allowed_updates=%5B%22message%22%5D")
        val results = json.optJSONArray("result") ?: return "No updates found"
        if (results.length() == 0) return "No recent messages"
        return buildString {
            appendLine("Recent messages (${results.length()}):")
            for (i in 0 until results.length()) {
                val update  = results.getJSONObject(i)
                val message = update.optJSONObject("message") ?: continue
                val from    = message.optJSONObject("from")
                val name    = from?.optString("first_name", "Unknown") ?: "Unknown"
                val text    = message.optString("text", "[no text]")
                val chatId  = message.optJSONObject("chat")?.optLong("id")
                appendLine("• $name (chat: $chatId): ${text.take(100)}")
            }
        }.trim()
    }

    private fun getChatInfo(token: String, chatId: String): String {
        val json = get(token, "getChat?chat_id=${encode(chatId)}")
        val result = json.optJSONObject("result") ?: return "No info"
        return buildString {
            appendLine("Chat info for $chatId:")
            appendLine("  Type: ${result.optString("type", "unknown")}")
            val title = result.optString("title", "")
            val uname = result.optString("username", "")
            if (title.isNotBlank()) appendLine("  Title: $title")
            if (uname.isNotBlank()) appendLine("  Username: @$uname")
            appendLine("  ID: ${result.optLong("id")}")
        }.trim()
    }

    private fun get(token: String, method: String): JSONObject {
        val url      = "$API$token/$method"
        val request  = Request.Builder().url(url).build()
        return http.newCall(request).execute().use { response ->
            val payload = JSONObject(response.body?.string() ?: "{}")
            if (!response.isSuccessful || !payload.optBoolean("ok", false)) {
                throw TelegramApiException(response.code, payload.optString("description", "Telegram request failed"))
            }
            payload
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private class TelegramApiException(val statusCode: Int, val providerDescription: String) : Exception()
}
