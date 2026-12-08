package com.airi.assistant.execution.modelcenter

import com.airi.assistant.execution.CloudProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder

interface ProviderModelDiscovery {
    val providerId: String
    val provider: CloudProvider
    suspend fun discover(connection: ProviderConnection, apiKey: String): DiscoveryResult
}

class HttpProviderModelDiscovery(
    override val providerId: String,
    override val provider: CloudProvider,
    private val endpoint: String,
    private val source: CatalogSource = CatalogSource.PROVIDER_API,
) : ProviderModelDiscovery {
    override suspend fun discover(connection: ProviderConnection, apiKey: String): DiscoveryResult = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() && provider != CloudProvider.CUSTOM) {
            return@withContext DiscoveryResult.Failure(connection, DiscoveryFailure(DiscoveryFailureKind.INVALID_KEY, safeMessage = "API key is required"))
        }
        val now = System.currentTimeMillis()
        try {
            val models = fetchAll(apiKey, now)
            if (models.isEmpty()) {
                DiscoveryResult.Failure(connection, DiscoveryFailure(DiscoveryFailureKind.PARSE, safeMessage = "Provider returned no usable models"))
            } else {
                DiscoveryResult.Success(models, connection.copy(status = ConnectionStatus.VALID, lastValidatedAt = now, lastError = null))
            }
        } catch (e: DiscoveryHttpException) {
            val kind = when (e.code) {
                401 -> DiscoveryFailureKind.INVALID_KEY
                403 -> DiscoveryFailureKind.FORBIDDEN
                429 -> DiscoveryFailureKind.RATE_LIMITED
                in 500..599 -> DiscoveryFailureKind.SERVER
                else -> DiscoveryFailureKind.NETWORK
            }
            DiscoveryResult.Failure(connection.copy(status = ConnectionStatus.INVALID, lastValidatedAt = now), DiscoveryFailure(kind, e.code, safeMessageFor(kind)))
        } catch (_: SocketTimeoutException) {
            DiscoveryResult.Failure(connection.copy(status = ConnectionStatus.DEGRADED, lastValidatedAt = now), DiscoveryFailure(DiscoveryFailureKind.TIMEOUT, safeMessage = "Provider validation timed out"))
        } catch (_: IOException) {
            DiscoveryResult.Failure(connection.copy(status = ConnectionStatus.DEGRADED, lastValidatedAt = now), DiscoveryFailure(DiscoveryFailureKind.NETWORK, safeMessage = "Provider could not be reached"))
        } catch (_: Exception) {
            DiscoveryResult.Failure(connection.copy(status = ConnectionStatus.DEGRADED, lastValidatedAt = now), DiscoveryFailure(DiscoveryFailureKind.PARSE, safeMessage = "Provider response was invalid"))
        }
    }

    private fun fetchAll(apiKey: String, now: Long): List<ProviderModelDescriptor> {
        val all = LinkedHashMap<String, ProviderModelDescriptor>()
        var cursor: String? = null
        repeat(MAX_PAGES) {
            val url = buildUrl(cursor)
            val response = request(url, apiKey)
            val page = parse(response, now)
            page.forEach { all[it.identity] = it }
            val root = org.json.JSONObject(response)
            cursor = root.optString("next_page_token").takeIf { it.isNotBlank() }
                ?: root.optString("next_cursor").takeIf { it.isNotBlank() }
                ?: root.optString("after").takeIf { it.isNotBlank() && root.optBoolean("has_more", false) }
            if (paginationParameter() == null) cursor = null
            if (cursor == null || page.isEmpty()) return all.values.toList()
        }
        return all.values.toList()
    }

    private fun request(url: String, apiKey: String): String {
        val requestUrl = if (provider == CloudProvider.GEMINI) {
            val separator = if ('?' in url) '&' else '?'
            "$url${separator}key=${URLEncoder.encode(apiKey, "UTF-8")}"
        } else url
        val connection = (URL(requestUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            if (apiKey.isNotBlank() && provider != CloudProvider.GEMINI) {
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("x-api-key", apiKey)
            }
            if (provider == CloudProvider.ANTHROPIC) setRequestProperty("anthropic-version", "2023-06-01")
        }
        return try {
            val code = connection.responseCode
            if (code !in 200..299) throw DiscoveryHttpException(code)
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun buildUrl(cursor: String?): String {
        if (cursor == null) return endpoint
        val parameter = paginationParameter() ?: return endpoint
        val separator = if ('?' in endpoint) '&' else '?'
        return "$endpoint${separator}$parameter=${URLEncoder.encode(cursor, "UTF-8")}"
    }

    private fun paginationParameter(): String? = when (provider) {
        CloudProvider.GEMINI -> "pageToken"
        CloudProvider.OPENAI, CloudProvider.KIMI, CloudProvider.CUSTOM -> "after"
        // OpenRouter's model endpoint currently returns a complete catalog and
        // has no documented cursor contract; never invent one.
        CloudProvider.OPENROUTER, CloudProvider.ANTHROPIC, CloudProvider.BRAVE -> null
    }

    private fun parse(body: String, now: Long): List<ProviderModelDescriptor> = when (provider) {
        CloudProvider.GEMINI -> ProviderModelParsers.gemini(body, now)
        CloudProvider.ANTHROPIC -> ProviderModelParsers.anthropic(body, now)
        CloudProvider.OPENROUTER -> ProviderModelParsers.openRouter(body, now)
        else -> ProviderModelParsers.openAiCompatible(providerId, provider, body, now, source, endpoint)
    }

    private fun safeMessageFor(kind: DiscoveryFailureKind): String = when (kind) {
        DiscoveryFailureKind.INVALID_KEY -> "Provider rejected the API key"
        DiscoveryFailureKind.FORBIDDEN -> "Provider denied access to model discovery"
        DiscoveryFailureKind.RATE_LIMITED -> "Provider rate limit reached"
        DiscoveryFailureKind.SERVER -> "Provider is temporarily unavailable"
        else -> "Provider discovery failed"
    }

    private class DiscoveryHttpException(val code: Int) : IOException()

    private companion object {
        const val MAX_PAGES = 20
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 15_000
    }
}

object ProviderModelDiscoveries {
    fun groq(): ProviderModelDiscovery = HttpProviderModelDiscovery("groq", CloudProvider.CUSTOM, "https://api.groq.com/openai/v1/models")

    fun forProvider(provider: CloudProvider): ProviderModelDiscovery? = when (provider) {
        CloudProvider.OPENAI -> HttpProviderModelDiscovery("openai", provider, "https://api.openai.com/v1/models")
        CloudProvider.ANTHROPIC -> HttpProviderModelDiscovery("anthropic", provider, "https://api.anthropic.com/v1/models")
        CloudProvider.GEMINI -> HttpProviderModelDiscovery("gemini", provider, "https://generativelanguage.googleapis.com/v1beta/models")
        CloudProvider.OPENROUTER -> HttpProviderModelDiscovery("openrouter", provider, "https://openrouter.ai/api/v1/models", CatalogSource.OPENROUTER_API)
        // Groq is intentionally represented as CUSTOM in the legacy runtime;
        // retain its provider identity in the model-center namespace.
        CloudProvider.CUSTOM -> null
        CloudProvider.KIMI -> HttpProviderModelDiscovery("kimi", provider, "https://api.moonshot.cn/v1/models")
        CloudProvider.BRAVE -> null
    }
}
