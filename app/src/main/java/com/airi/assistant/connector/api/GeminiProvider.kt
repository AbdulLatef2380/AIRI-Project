package com.airi.assistant.connector.api

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Google Gemini (Generative Language API) provider.
 *
 * Endpoint:
 *   `https://generativelanguage.googleapis.com/v1beta/models/<model>:generateContent`
 *
 * The key is sent in the `x-goog-api-key` header, NOT in the query string (K1): URLs end up in
 * proxy logs, OkHttp logs and exception messages; headers do not. Error bodies are passed
 * through [SecretRedactor] before they are thrown.
 *
 * Configuration:
 *   - `apiKey`  required
 *   - `model`   defaults to `gemini-flash-latest` (the same alias the chat adapter uses). The previous
 *               default `gemini-1.5-flash` was discontinued by Google and returns errors.
 *
 * Per-request param overrides:
 *   - `model`        switch model
 *   - `temperature`  Double, default 0.7
 *   - `max_tokens`   Int,    default 1024, raised to a 4096 floor (mapped to `maxOutputTokens`;
 *                    thinking models spend part of this budget on hidden reasoning)
 *
 * Response shape:
 *   { "candidates": [ { "content": { "parts": [ { "text": "..." } ] } } ] }
 */
class GeminiProvider(
    private val keyProvider: () -> String?,
    private val defaultModel: String = "gemini-flash-latest",
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
    private val httpClient: OkHttpClient = OpenAiProvider.defaultHttpClient(),
) : RemoteLlmConnector.Provider {

    override val label: String = "gemini"

    override fun isConfigured(): Boolean = !keyProvider().isNullOrBlank()

    override suspend fun complete(prompt: String, params: Map<String, String>): String =
        withContext(Dispatchers.IO) {
            val key = keyProvider()
                ?: throw IOException("Gemini key missing")

            val model = params["model"] ?: defaultModel

            // Build multi-turn contents array. Gemini is stateless — every call must
            // carry the full conversation history. History is passed via params["history_json"]
            // as a JSON array of {"role":"user"|"assistant","text":"..."} objects.
            // "assistant" role is converted to "model" per the Gemini API specification.
            val historyJson = params[PARAM_HISTORY_JSON]?.takeIf { it.isNotBlank() }
            val contents    = com.google.gson.JsonArray()
            if (historyJson != null) {
                runCatching {
                    val parsed = com.google.gson.JsonParser.parseString(historyJson).asJsonArray
                    for (entry in parsed) {
                        val obj     = entry.asJsonObject
                        val role    = obj.get("role")?.asString ?: "user"
                        val text    = obj.get("text")?.asString ?: continue
                        val apiRole = if (role == "assistant") "model" else "user"
                        val turn    = JsonObject().apply {
                            addProperty("role", apiRole)
                            add("parts", Gson().toJsonTree(listOf(mapOf("text" to text))))
                        }
                        contents.add(turn)
                    }
                }.onFailure { e ->
                    android.util.Log.w("GeminiProvider", "history_json parse failed: \${e.message}")
                }
            }
            val currentTurn = JsonObject().apply {
                addProperty("role", "user")
                add("parts", Gson().toJsonTree(listOf(mapOf("text" to prompt))))
            }
            contents.add(currentTurn)

            val body = JsonObject().apply {
                add("contents", contents)
                add("generationConfig", JsonObject().apply {
                    addProperty("temperature",     params["temperature"]?.toDoubleOrNull() ?: 0.7)
                    addProperty("maxOutputTokens", maxOf(params["max_tokens"]?.toIntOrNull() ?: 1024, 4096))
                })
            }.toString()

            // K1: the key travels in a header, never in the URL, so it cannot leak through
            // proxy logs, OkHttp logging or exception messages that embed the request URL.
            val url = "${baseUrl.trimEnd('/')}/models/${model}:generateContent"

            val req = Request.Builder()
                .url(url)
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", key)
                .post(body.toRequestBody(JSON))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("gemini http ${resp.code}: ${SecretRedactor.redact(text, key).take(400)}")
                }
                extractContent(text)
            }
        }

    private fun extractContent(json: String): String {
        val root = JsonParser.parseString(json).asJsonObject
        val candidates = root.getAsJsonArray("candidates")
            ?: throw IOException("gemini: no 'candidates'")
        if (candidates.size() == 0) throw IOException("gemini: empty candidates")
        val parts = candidates[0].asJsonObject
            .getAsJsonObject("content")
            ?.getAsJsonArray("parts")
            ?: throw IOException("gemini: no 'parts'")
        val sb = StringBuilder()
        for (i in 0 until parts.size()) {
            sb.append(parts[i].asJsonObject.get("text")?.asString.orEmpty())
        }
        if (sb.isEmpty()) throw IOException("gemini: empty text parts")
        return sb.toString()
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        /** Key in [params] map for prior conversation turns as JSON array {"role","text"}. */
        const val PARAM_HISTORY_JSON = "history_json"
    }
}
