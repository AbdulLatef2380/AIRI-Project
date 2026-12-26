package com.airi.assistant.tools.execution

import android.content.Context
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.cloud.GeminiAdapter
import com.airi.assistant.execution.cloud.OpenAIAdapter
import com.airi.assistant.execution.cloud.OpenRouterAdapter
import com.airi.assistant.execution.prefs.ExecModePreferences
import com.airi.assistant.execution.security.SecureApiKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Web search through the chat model's own provider and saved key.
 * Returns null when that is not possible, so callers fall back to keyless search.
 */
internal object ProviderWebSearch {
    private val client = com.airi.assistant.net.SharedHttp.newBuilder()
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun search(context: Context, query: String): String? = try {
        val preferences = ExecModePreferences(context)
        val provider = preferences.preferredProvider
        val key = if (preferences.effectiveMode == ExecutionMode.LOCAL_ONLY) null
        else SecureApiKeyStore(context).getKey(provider)
        val request = key?.let { buildRequest(provider, it, query) }
        if (request == null) null else runInterruptible(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null
                else parse(provider, JSONObject(response.body?.string().orEmpty()))
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun buildRequest(provider: CloudProvider, key: String, query: String): Request? {
        val tools = { type: String -> JSONArray().put(JSONObject().put("type", type)) }
        val builder = Request.Builder()
        val body = when (provider) {
            CloudProvider.GEMINI -> {
                builder.url("https://generativelanguage.googleapis.com/v1beta/interactions")
                    .header("x-goog-api-key", key)
                JSONObject().put("model", GeminiAdapter.DEFAULT_MODEL).put("input", query)
                    .put("tools", tools("google_search"))
            }
            CloudProvider.OPENAI -> {
                builder.url("https://api.openai.com/v1/responses").header("Authorization", "Bearer $key")
                JSONObject().put("model", OpenAIAdapter.providerDefaultModel(provider)).put("input", query)
                    .put("tools", tools("web_search"))
            }
            CloudProvider.OPENROUTER -> {
                builder.url("https://openrouter.ai/api/v1/chat/completions").header("Authorization", "Bearer $key")
                JSONObject().put("model", OpenRouterAdapter.DEFAULT_MODEL)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", query)))
                    .put("tools", tools("openrouter:web_search"))
            }
            else -> return null
        }
        return builder.post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
    }

    /** The answer text followed by the cited source URLs; null when there is no text. */
    fun parse(provider: CloudProvider, root: JSONObject): String? {
        val blocks = mutableListOf<JSONObject>()
        if (provider == CloudProvider.OPENROUTER) {
            root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.let { blocks += it }
        } else {
            val items = root.optJSONArray(if (provider == CloudProvider.GEMINI) "steps" else "output")
            for (i in 0 until (items?.length() ?: 0)) {
                val content = items?.optJSONObject(i)?.optJSONArray("content") ?: continue
                for (j in 0 until content.length()) content.optJSONObject(j)?.let { blocks += it }
            }
        }
        val text = blocks.mapNotNull { block ->
            listOf("text", "content").map { block.opt(it) }.filterIsInstance<String>().firstOrNull()
        }.joinToString("\n").trim()
        if (text.isEmpty()) return null
        val sources = linkedSetOf<String>()
        blocks.forEach { block ->
            val notes = block.optJSONArray("annotations")
            for (i in 0 until (notes?.length() ?: 0)) {
                val note = notes?.optJSONObject(i) ?: continue
                val url = (note.optJSONObject("url_citation") ?: note).optString("url")
                if (url.startsWith("http")) sources += url
            }
        }
        val answer = text.take(6_000)
        return if (sources.isEmpty()) answer
        else answer + "\n\nSources:\n" + sources.take(8).joinToString("\n")
    }
}
