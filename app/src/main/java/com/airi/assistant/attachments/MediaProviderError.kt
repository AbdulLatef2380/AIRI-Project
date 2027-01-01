package com.airi.assistant.attachments

import com.airi.assistant.connector.api.SecretRedactor
import org.json.JSONObject

/** Turns a provider's failure reply into a short, key-free reason. */
internal object MediaProviderError {
    private const val MAX_DETAIL_CHARS = 300

    fun detail(body: String, key: String): String {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return ""
        val error = json.opt("error")
        val text = when {
            error is JSONObject -> error.optString("message")
            error is String -> error
            else -> json.optString("message")
        }
        return SecretRedactor.redact(text, key).replace(Regex("\\s+"), " ").trim().take(MAX_DETAIL_CHARS)
    }

    fun http(code: Int, body: String, key: String): String {
        val hint = when (code) {
            401, 403 -> "Check the API key and model access."
            402, 429 -> "Check the provider quota or balance."
            else -> ""
        }
        return listOf("Media provider returned HTTP $code.", detail(body, key), hint)
            .filter { it.isNotBlank() }.joinToString(" ")
    }
}
