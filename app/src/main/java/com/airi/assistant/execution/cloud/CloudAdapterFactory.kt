package com.airi.assistant.execution.cloud

import android.content.Context
import android.util.Log
import com.airi.assistant.ai.remote.RemoteModelRegistry
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.security.SecureApiKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Factory that constructs the correct [CloudProviderAdapter] for a given
 * [CloudProvider] preference.
 *
 * ## Key resolution order
 * 1. [SecureApiKeyStore] (encrypted EncryptedSharedPreferences) — preferred
 * 2. [RemoteModelRegistry.getActive().apiKey] — legacy fallback (plaintext)
 *    Used transparently to preserve backward compatibility with keys that
 *    were entered before the encrypted store was introduced.
 *
 * The factory never exposes key values in logs. It only reports presence.
 *
 * ## Custom endpoints
 * [CloudProvider.CUSTOM] uses [RemoteModelRegistry.getActive()] for both
 * the base URL and the API key, delegating to [OpenAIAdapter] (the most
 * common custom server format).
 *
 * ## Caching
 * Adapters are lightweight (no coroutine scope, no state) so a new instance
 * can be created per-request. [create] is idempotent and cheap.
 */
object CloudAdapterFactory {

    private const val TAG = "AIRI_CloudAdapterFactory"

    /**
     * Sentinel stored in SecureApiKeyStore.CUSTOM for LOCAL_SERVER providers
     * (Ollama, LM Studio) that require no API key. OpenAIAdapter's null-key
     * guard passes because this value is non-blank. The Authorization header
     * sent is "Bearer no-auth-local-server". Ollama, LM Studio, and standard
     * OpenAI-compatible local servers ignore the Authorization header when
     * running without auth enabled.
     */
    private const val NO_AUTH_SENTINEL = "no-auth-local-server"

    /**
     * Create the best adapter for [provider].
     *
     * For [CloudProvider.OPENROUTER], the optional [request] parameter
     * enables task-based model selection via [OpenRouterAdapter.selectModel].
     * When null, the default model is used (safe for providers that don't
     * support per-request model selection).
     */
    fun create(
        provider: CloudProvider,
        context:  Context,
        request:  com.airi.assistant.execution.ExecutionRequest? = null,
        transport: CloudHttpTransport = DefaultCloudHttpTransport
    ): CloudProviderAdapter {
        val keyStore = SecureApiKeyStore(context)
        logPresence(provider, keyStore, context)

        return when (provider) {
            CloudProvider.GEMINI     -> {
                // RemoteModelRegistry is shared across providers.
                // Using RemoteModelRegistry.getActive()?.name here caused cross-provider
                // contamination: if the user had Groq ("llama-3.3-70b-versatile") active
                // before switching to Gemini, GeminiAdapter received "llama-3.3-70b-versatile"
                // as its model — causing Gemini API 404 manifesting as spurious timeouts.
                //
                // Read the model name from EmbeddedProviderConfig, which is scoped
                // to the provider type, not from the shared RemoteModelRegistry.
                // A media model saved by an older build as the chat model cannot take tools: answer the
                // chat with the default model. Image and video generation use their own model ids.
                val geminiModel = normalizeGeminiModel(resolveRequestedModel(provider, request))
                    ?.takeIf(ChatModelPolicy::isChatModel)
                    ?: EmbeddedProviderConfig.getActiveProvider(context)
                    ?.takeIf { it.provider == CloudProvider.GEMINI }
                    ?.defaultModel
                    ?.let(::normalizeGeminiModel)
                    ?.takeIf(ChatModelPolicy::isChatModel)
                    ?: GeminiAdapter.DEFAULT_MODEL
                Log.d(TAG, "GEMINI: model=$geminiModel (from EmbeddedProviderConfig)")
                GeminiAdapter(keyStore, geminiModel, transport)
            }
            CloudProvider.OPENAI     -> OpenAIAdapter(
                keyStore, CloudProvider.OPENAI,
                model = resolveRequestedModel(provider, request) ?: OpenAIAdapter.providerDefaultModel(provider),
                transport = transport
            )
            CloudProvider.ANTHROPIC  -> AnthropicAdapter(
                keyStore,
                model = resolveRequestedModel(provider, request) ?: AnthropicAdapter.DEFAULT_MODEL,
                transport = transport
            )
            CloudProvider.OPENROUTER -> {
                // Intelligent model selection: pick the best OpenRouter model
                // for this specific request's task type and capabilities.
                // Falls back to DEFAULT_MODEL when request is null.
                val selectedModel = resolveRequestedModel(provider, request)
                    ?.takeIf(ChatModelPolicy::isChatModel)
                    ?: request?.let { OpenRouterAdapter.selectModel(it) }
                    ?: OpenRouterAdapter.DEFAULT_MODEL
                Log.i(TAG, "OPENROUTER: selected model=$selectedModel " +
                    "queryType=${request?.queryType} vision=${request?.requiresVision}")
                OpenRouterAdapter(keyStore, selectedModel, transport)
            }
            CloudProvider.KIMI       -> OpenAIAdapter(
                keyStore, CloudProvider.KIMI,
                model = resolveRequestedModel(provider, request) ?: OpenAIAdapter.providerDefaultModel(provider),
                transport = transport
            )
            CloudProvider.CUSTOM     -> if (request?.requestedProviderId?.equals("groq", ignoreCase = true) == true) {
                buildGroqAdapter(keyStore, request, transport)
            } else buildCustomAdapter(keyStore, context, request, transport)
            CloudProvider.BRAVE      -> throw IllegalArgumentException(
                "BRAVE is a search API key, not an LLM provider. Use SearchTool instead of CloudAdapterFactory."
            )
        }
    }

    /**
     * Resolve the wire model without silently replacing an explicit user choice.
     * A requested model is accepted only for the provider that owns the request.
     */
    fun resolveRequestedModel(
        provider: CloudProvider,
        request: com.airi.assistant.execution.ExecutionRequest?
    ): String? = request
        ?.takeIf {
            it.requestedProviderId.equals(provider.name, ignoreCase = true) ||
                (provider == CloudProvider.CUSTOM && it.requestedProviderId.equals("groq", ignoreCase = true))
        }
        ?.requestedModelId
        ?.trim()
        ?.takeIf { it.isNotBlank() }

    /**
     * Migrate IDs written by older AIRI catalog versions at the wire boundary.
     * The registry is persisted, so changing only the catalog does not repair an
     * already-active model on a user's device.
     */
    private fun normalizeGeminiModel(model: String?): String? = model
        ?.trim()
        ?.takeIf { it.isNotBlank() }

    /**
     * Create adapters for ALL providers that currently have a key configured.
     * Used by diagnostics to report key presence.
     */
    fun availableProviders(context: Context): List<CloudProvider> {
        val keyStore = SecureApiKeyStore(context)
        return CloudProvider.entries.filter { provider ->
            when (provider) {
                CloudProvider.CUSTOM -> RemoteModelRegistry.getActive() != null
                else                 -> keyStore.hasKey(provider)
            }
        }
    }

    // ── Internals ─────────────────────────────────────────────────────────────

    private fun buildCustomAdapter(
        keyStore: SecureApiKeyStore,
        context: Context,
        request: com.airi.assistant.execution.ExecutionRequest? = null,
        transport: CloudHttpTransport = DefaultCloudHttpTransport
    ): CloudProviderAdapter {
        // A turn is bound to the server that was active at dispatch (see CustomEndpointPin); only an unpinned
        // request follows the registry's current active entry.
        val pinnedUrl = request?.let { CustomEndpointPin.serverUrlFor(it.requestedModelId) }
        val remote = if (pinnedUrl == null) {
            RemoteModelRegistry.getActive()
        } else {
            RemoteModelRegistry.getAll().firstOrNull { it.serverUrl == pinnedUrl }
                ?: throw IllegalStateException("The custom server selected for this request is no longer configured")
        }
        if (remote != null) {
            Log.i(TAG, "CUSTOM_REMOTE_MODEL_CONFIGURED")
            val requestedModel = resolveRequestedModel(CloudProvider.CUSTOM, request)
            return object : OpenAIAdapter(
                keyStore, CloudProvider.CUSTOM, remote.serverUrl,
                requestedModel ?: remote.name, transport
            ) {
                override val isAvailable: Boolean get() = true

                // Discover the active model for local OpenAI-compatible providers.
                // effectiveModel starts as remote.name (= config.defaultModel after Fix C,
                // e.g. "llama3.2" for Ollama, "local-model" for LM Studio ≤0.2.x). On
                // every keyless request we query GET /v1/models to get the actual loaded
                // model ID. This overrides stale catalog placeholders automatically and
                // silently resolves the LM Studio "local-model" issue (RC-6).
                // The property is instance-scoped; adapters are recreated per-request
                // (factory KDoc), so discovery re-runs per request. The GET /v1/models
                // call to localhost typically completes in < 10 ms.
                private var effectiveModel: String = requestedModel ?: remote.name
                override val model: String get() = effectiveModel

                override suspend fun streamGenerate(
                    request: com.airi.assistant.execution.ExecutionRequest,
                    onToken: suspend (String) -> Unit,
                    onUsage: suspend (Int, Int) -> Unit
                ): CloudProviderAdapter.AdapterResult {
                    // ── Credential handling ───────────────────────────────────────────
                    when {
                        remote.apiKey.isNotBlank() -> {
                            // Always write the active remote key so
                            // it overwrites any previously-stored sentinel or stale key. Ensures
                            // that switching between providers (e.g. Groq → custom server) always
                            // uses the correct credential without requiring an app restart.
                            keyStore.saveKey(CloudProvider.CUSTOM, remote.apiKey)
                            Log.i(TAG, "CUSTOM: key written/updated in SecureApiKeyStore")
                        }
                        else -> {
                            // A keyless active endpoint must never inherit a credential that was
                            // saved for an earlier custom endpoint. The sentinel preserves the
                            // adapter's non-blank-key contract without disclosing that credential.
                            keyStore.saveKey(CloudProvider.CUSTOM, NO_AUTH_SENTINEL)
                            Log.i(TAG, "CUSTOM: keyless endpoint configured")
                        }
                    }
                    // ── Model discovery for local providers ───────────────────────────
                    // When the server has no API key it is a LOCAL_SERVER (Ollama, LM
                    // Studio). Discover the first currently-loaded model via GET /v1/models
                    // and use it in the request, overriding the catalog placeholder.
                    // Falls back to remote.name (catalog defaultModel) on failure.
                    if (remote.apiKey.isBlank() && requestedModel == null) {
                        val discovered = discoverFirstModel(remote.serverUrl, transport)
                        if (discovered != null) {
                            if (discovered != effectiveModel) {
                                Log.i(TAG, "CUSTOM: model discovery → '$discovered' (was '$effectiveModel')")
                            }
                            effectiveModel = discovered
                        } else {
                            Log.d(TAG, "CUSTOM: model discovery unavailable — using fallback '$effectiveModel'")
                        }
                    }
                    return super.streamGenerate(request, onToken, onUsage)
                }
            }
        }
        // No remote provider is configured; expose an unavailable backend.
        Log.w(TAG, "CUSTOM: no RemoteModel configured")
        return object : OpenAIAdapter(keyStore, CloudProvider.CUSTOM) {
            override val isAvailable: Boolean get() = false
        }
    }

    /** Groq is OpenAI-compatible, but its endpoint and credential namespace are provider-owned. */
    private fun buildGroqAdapter(
        keyStore: SecureApiKeyStore,
        request: com.airi.assistant.execution.ExecutionRequest?,
        transport: CloudHttpTransport,
    ): CloudProviderAdapter = object : OpenAIAdapter(
        keyStore,
        CloudProvider.CUSTOM,
        "https://api.groq.com/openai/v1",
        resolveRequestedModel(CloudProvider.CUSTOM, request) ?: "llama-3.3-70b-versatile",
        transport,
    ) {
        override val isAvailable: Boolean get() = keyStore.hasKey(CloudProvider.CUSTOM)
    }

    /**
     * Query the OpenAI-compatible `/v1/models` endpoint to discover
     * the first model currently loaded on a local server.
     *
     * Used by [buildCustomAdapter] for LOCAL_SERVER providers (Ollama, LM Studio)
     * whose loaded model ID is not known at catalog definition time. Returns the
     * first `id` field found in the `data` array of the standard response:
     * ```json
     * {"object":"list","data":[{"id":"llama-3.2-3b-instruct","object":"model"},…]}
     * ```
     * Returns `null` if the endpoint is unreachable, times out, or contains no
     * model entries. The caller falls back to the catalog's `defaultModel` on null.
     *
     * Connect and read are each bounded to 3 s; the call runs on [Dispatchers.IO].
     */
    private suspend fun discoverFirstModel(
        baseUrl: String,
        transport: CloudHttpTransport = DefaultCloudHttpTransport
    ): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = transport.open("$baseUrl/models").apply {
                    connectTimeout = 3_000
                    readTimeout    = 3_000
                    requestMethod  = "GET"
                    setRequestProperty("Accept", "application/json")
                }
                val code = conn.responseCode
                if (code !in 200..299) { conn.disconnect(); return@runCatching null }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                // Minimal hand-rolled JSON parser: find the first "id" value inside
                // the "data" array. Searches past "data" to skip the top-level
                // "object":"list" key which also contains an "id"-like structure.
                val dataIdx = body.indexOf("\"data\"")
                val from    = if (dataIdx >= 0) dataIdx else 0
                val idIdx   = body.indexOf("\"id\"", from)
                if (idIdx < 0) return@runCatching null
                val colon = body.indexOf(":", idIdx)
                if (colon < 0) return@runCatching null
                val after = body.substring(colon + 1).trimStart()
                if (!after.startsWith("\"")) return@runCatching null
                var i = 1
                val sb = StringBuilder()
                while (i < after.length && after[i] != '"') {
                    if (after[i] == '\\') i++
                    if (i < after.length) sb.append(after[i++])
                }
                sb.toString().takeIf { it.isNotBlank() }
            }.getOrNull()
        }

    private fun logPresence(provider: CloudProvider, keyStore: SecureApiKeyStore, context: Context) {
        val has = when (provider) {
            CloudProvider.CUSTOM -> RemoteModelRegistry.getActive() != null || keyStore.hasKey(provider)
            else                 -> keyStore.hasKey(provider)
        }
        Log.d(TAG, "create: provider=${provider.name} hasKey=$has")
    }
}
