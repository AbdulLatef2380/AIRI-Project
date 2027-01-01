package com.airi.assistant.execution.modelcenter

import com.airi.assistant.execution.CloudProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.URI

interface ProviderModelDiscovery {
    val providerId: String
    val provider: CloudProvider
    suspend fun discover(connection: ProviderConnection, apiKey: String): DiscoveryResult
}

data class ProviderDiscoveryHttpRequest(
    val url: String,
    val headers: Map<String, String>,
    val connectTimeoutMs: Int,
    val readTimeoutMs: Int,
)

data class ProviderDiscoveryHttpResponse(val statusCode: Int, val body: String)

fun interface ProviderDiscoveryHttpTransport {
    @Throws(IOException::class)
    fun execute(request: ProviderDiscoveryHttpRequest): ProviderDiscoveryHttpResponse
}

/** Production transport. Its injectable boundary keeps provider contracts deterministic in unit tests. */
object UrlConnectionProviderDiscoveryTransport : ProviderDiscoveryHttpTransport {
    override fun execute(request: ProviderDiscoveryHttpRequest): ProviderDiscoveryHttpResponse {
        val connection = (URL(request.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = request.connectTimeoutMs
            readTimeout = request.readTimeoutMs
            instanceFollowRedirects = false
            request.headers.forEach(::setRequestProperty)
        }
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            ProviderDiscoveryHttpResponse(code, body)
        } finally {
            connection.disconnect()
        }
    }
}

class HttpProviderModelDiscovery(
    override val providerId: String,
    override val provider: CloudProvider,
    private val endpoint: String,
    private val source: CatalogSource = CatalogSource.PROVIDER_API,
    private val requiresApiKey: Boolean = provider != CloudProvider.CUSTOM,
    private val transport: ProviderDiscoveryHttpTransport = UrlConnectionProviderDiscoveryTransport,
) : ProviderModelDiscovery {
    override suspend fun discover(connection: ProviderConnection, apiKey: String): DiscoveryResult = withContext(Dispatchers.IO) {
        if (requiresApiKey && apiKey.isBlank()) {
            return@withContext DiscoveryResult.Failure(
                connection,
                DiscoveryFailure(DiscoveryFailureKind.INVALID_KEY, safeMessage = "API key is required"),
            )
        }
        val now = System.currentTimeMillis()
        try {
            val models = fetchAll(apiKey, now)
            if (models.isEmpty()) {
                DiscoveryResult.Failure(
                    connection,
                    DiscoveryFailure(DiscoveryFailureKind.PARSE, safeMessage = "Provider returned no usable models"),
                )
            } else {
                DiscoveryResult.Success(
                    models,
                    connection.copy(status = ConnectionStatus.VALID, lastValidatedAt = now, lastError = null),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DiscoveryHttpException) {
            val kind = when (e.code) {
                401 -> DiscoveryFailureKind.INVALID_KEY
                403 -> DiscoveryFailureKind.FORBIDDEN
                429 -> DiscoveryFailureKind.RATE_LIMITED
                404 -> DiscoveryFailureKind.UNSUPPORTED
                in 500..599 -> DiscoveryFailureKind.SERVER
                else -> DiscoveryFailureKind.NETWORK
            }
            val status = when (kind) {
                DiscoveryFailureKind.INVALID_KEY, DiscoveryFailureKind.FORBIDDEN -> ConnectionStatus.INVALID
                else -> ConnectionStatus.DEGRADED
            }
            DiscoveryResult.Failure(
                connection.copy(status = status, lastValidatedAt = now),
                DiscoveryFailure(kind, e.code, safeMessageFor(kind)),
            )
        } catch (_: SocketTimeoutException) {
            DiscoveryResult.Failure(
                connection.copy(status = ConnectionStatus.DEGRADED, lastValidatedAt = now),
                DiscoveryFailure(DiscoveryFailureKind.TIMEOUT, safeMessage = "Provider validation timed out"),
            )
        } catch (_: IOException) {
            DiscoveryResult.Failure(
                connection.copy(status = ConnectionStatus.DEGRADED, lastValidatedAt = now),
                DiscoveryFailure(DiscoveryFailureKind.NETWORK, safeMessage = "Provider could not be reached"),
            )
        } catch (_: Exception) {
            DiscoveryResult.Failure(
                connection.copy(status = ConnectionStatus.DEGRADED, lastValidatedAt = now),
                DiscoveryFailure(DiscoveryFailureKind.PARSE, safeMessage = "Provider response was invalid"),
            )
        }
    }

    private fun fetchAll(apiKey: String, now: Long): List<ProviderModelDescriptor> {
        val all = LinkedHashMap<String, ProviderModelDescriptor>()
        val visitedUrls = mutableSetOf<String>()
        var cursor: String? = null
        var pages = 0
        while (pages < MAX_PAGES) {
            val url = buildUrl(cursor)
            if (!visitedUrls.add(url)) throw InvalidPaginationException()
            val response = transport.execute(ProviderDiscoveryHttpRequest(
                url = addGeminiKey(url, apiKey),
                headers = requestHeaders(apiKey),
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
            ))
            if (response.statusCode !in 200..299) throw DiscoveryHttpException(response.statusCode)
            val root = JSONObject(response.body)
            val page = parse(response.body, now)
            page.forEach { all[it.identity] = it }
            pages += 1

            cursor = nextPage(root)
            if (cursor == null) return all.values.toList()
            if (page.isEmpty()) throw InvalidPaginationException()
        }
        throw PaginationLimitException()
    }

    private fun requestHeaders(apiKey: String): Map<String, String> = buildMap {
        put("Accept", "application/json")
        when {
            provider == CloudProvider.ANTHROPIC -> {
                put("x-api-key", apiKey)
                put("anthropic-version", ANTHROPIC_API_VERSION)
            }
            provider != CloudProvider.GEMINI && apiKey.isNotBlank() -> put("Authorization", "Bearer $apiKey")
        }
    }

    private fun addGeminiKey(url: String, apiKey: String): String {
        if (provider != CloudProvider.GEMINI) return url
        val separator = if ('?' in url) '&' else '?'
        return "$url${separator}key=${URLEncoder.encode(apiKey, "UTF-8")}"
    }

    private fun buildUrl(cursor: String?): String {
        if (provider == CloudProvider.OPENROUTER) {
            if (cursor != null) return validateOpenRouterNextUrl(cursor)
            return "$endpoint?offset=0&limit=500"
        }
        if (cursor == null) return endpoint
        val parameter = paginationParameter() ?: throw InvalidPaginationException()
        val separator = if ('?' in endpoint) '&' else '?'
        return "$endpoint${separator}$parameter=${URLEncoder.encode(cursor, "UTF-8")}"
    }

    private fun nextPage(root: JSONObject): String? = when (provider) {
        CloudProvider.GEMINI -> root.optString("nextPageToken").takeIf(String::isNotBlank)
        CloudProvider.ANTHROPIC -> {
            if (!root.optBoolean("has_more", false)) null
            else root.optString("last_id").takeIf(String::isNotBlank) ?: throw InvalidPaginationException()
        }
        CloudProvider.OPENROUTER -> root.optJSONObject("links")
            ?.optString("next")
            ?.takeIf { it.isNotBlank() && it != "null" }
        else -> null
    }

    private fun validateOpenRouterNextUrl(next: String): String {
        val uri = runCatching { URI(next) }.getOrElse { throw InvalidPaginationException() }
        val normalized = if (uri.isAbsolute) uri else URI("https://openrouter.ai").resolve(uri)
        if (normalized.scheme != "https" || normalized.host != "openrouter.ai" || normalized.path != "/api/v1/models") {
            throw InvalidPaginationException()
        }
        return normalized.toASCIIString()
    }

    private fun paginationParameter(): String? = when (provider) {
        CloudProvider.GEMINI -> "pageToken"
        CloudProvider.ANTHROPIC -> "after_id"
        // OpenAI, Groq and Moonshot document no list-model pagination contract.
        CloudProvider.OPENAI, CloudProvider.KIMI, CloudProvider.CUSTOM, CloudProvider.BRAVE -> null
        CloudProvider.OPENROUTER -> null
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
        DiscoveryFailureKind.UNSUPPORTED -> "Provider does not support model discovery at this endpoint"
        else -> "Provider discovery failed"
    }

    private class DiscoveryHttpException(val code: Int) : IOException()
    private class InvalidPaginationException : Exception()
    private class PaginationLimitException : Exception()

    private companion object {
        const val MAX_PAGES = 20
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 15_000
        const val ANTHROPIC_API_VERSION = "2023-06-01"
    }
}

object ProviderModelDiscoveries {
    fun groq(): ProviderModelDiscovery = HttpProviderModelDiscovery(
        providerId = "groq",
        provider = CloudProvider.CUSTOM,
        endpoint = "https://api.groq.com/openai/v1/models",
        requiresApiKey = true,
    )

    fun forProvider(provider: CloudProvider): ProviderModelDiscovery? = when (provider) {
        CloudProvider.OPENAI -> HttpProviderModelDiscovery("openai", provider, "https://api.openai.com/v1/models")
        CloudProvider.ANTHROPIC -> HttpProviderModelDiscovery("anthropic", provider, "https://api.anthropic.com/v1/models")
        CloudProvider.GEMINI -> HttpProviderModelDiscovery("gemini", provider, "https://generativelanguage.googleapis.com/v1beta/models")
        CloudProvider.OPENROUTER -> HttpProviderModelDiscovery("openrouter", provider, "https://openrouter.ai/api/v1/models", CatalogSource.OPENROUTER_API, requiresApiKey = false)
        // Groq is intentionally represented as CUSTOM in the legacy runtime.
        CloudProvider.CUSTOM -> null
        CloudProvider.KIMI -> HttpProviderModelDiscovery("kimi", provider, "https://api.moonshot.ai/v1/models")
        CloudProvider.BRAVE -> null
    }
}
