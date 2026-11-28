package com.airi.assistant.execution.cloud

import org.json.JSONArray
import org.json.JSONObject

/**
 * Keeps the provider's own reason for the most recent failed request, sanitized, so the
 * error card can show WHY a request was rejected. [CloudErrorMapper] deliberately collapses a
 * provider body into a generic message, which made "rejected by provider" impossible to tell
 * apart from a bad key, a schema problem or a missing thought signature when no logcat is
 * available. Memory only; never persisted; secrets and URLs are removed before storage.
 */
object ProviderFailureDiagnostics {
    private val secretLike = Regex("(AIza[0-9A-Za-z_\\-]{20,}|sk-[0-9A-Za-z_\\-]{16,}|Bearer\\s+[0-9A-Za-z._\\-]{16,})")
    private val urlLike = Regex("https?://\\S+")
    private val whitespace = Regex("\\s+")

    @Volatile private var last: String = ""

    fun record(httpCode: Int, rawBody: String) {
        last = "HTTP $httpCode: ${extractReason(rawBody)}"
    }

    /** Returns the stored reason once and clears it. */
    fun consume(): String {
        val value = last
        last = ""
        return value
    }

    internal fun extractReason(rawBody: String): String {
        val message = runCatching { JSONObject(rawBody).optJSONObject("error")?.optString("message") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: runCatching { JSONArray(rawBody).optJSONObject(0)?.optJSONObject("error")?.optString("message") }.getOrNull()
                ?.takeIf { it.isNotBlank() }
            ?: rawBody
        return message
            .replace(secretLike, "[redacted]")
            .replace(urlLike, "[url]")
            .replace(whitespace, " ")
            .trim()
            .take(240)
    }
}
