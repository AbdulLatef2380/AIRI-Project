package com.airi.assistant.ai.remote

import org.json.JSONArray
import org.json.JSONObject

/**
 * Spec-compliant JSON helpers for the OpenAI-compatible custom-server path.
 *
 * Replaces the hand-written escaping/parsing that (audit 4.1):
 *  - did not decode `\uXXXX` (Arabic/CJK text from Python-based servers appeared as `\u0627...`),
 *  - mis-decoded `\\n` because of replace ordering,
 *  - did not escape `\t`, `\r` and other control characters (HTTP 400 on prompts containing a Tab).
 */
internal object RemoteJson {

    fun buildChatRequest(
        model: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        temperature: Float,
        stream: Boolean,
    ): String {
        val messages = JSONArray()
        if (systemPrompt.isNotBlank()) {
            messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        }
        messages.put(JSONObject().put("role", "user").put("content", userPrompt))
        return JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("max_tokens", maxTokens)
            // Float -> Double would serialise 0.8f as 0.800000011920929.
            .put("temperature", Math.round(temperature * 1000f) / 1000.0)
            .put("stream", stream)
            .toString()
    }

    /** Text of `choices[0].delta.content` for one SSE payload; empty when absent, null or invalid. */
    fun parseDeltaText(payload: String): String = runCatching {
        val choice = JSONObject(payload).optJSONArray("choices")?.optJSONObject(0) ?: return@runCatching ""
        val delta = choice.optJSONObject("delta") ?: return@runCatching ""
        if (delta.isNull("content")) "" else delta.optString("content", "")
    }.getOrDefault("")

    /**
     * Text of `choices[0].message.content` for a non-streaming response. When the body is not a
     * recognisable completion the raw body is returned, as the previous implementation did.
     */
    fun parseCompletionText(body: String): String = runCatching {
        val choice = JSONObject(body).optJSONArray("choices")?.optJSONObject(0) ?: return@runCatching body
        val message = choice.optJSONObject("message") ?: return@runCatching body
        if (message.isNull("content")) "" else message.optString("content", "").trim()
    }.getOrDefault(body)
}
