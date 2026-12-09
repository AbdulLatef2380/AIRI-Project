package com.airi.assistant.execution.modelcenter

import com.airi.assistant.execution.CloudProvider
import org.json.JSONArray
import org.json.JSONObject

/** Pure parsers for provider model-list contracts; no credentials or network state enter results. */
object ProviderModelParsers {
    fun openAiCompatible(
        providerId: String,
        provider: CloudProvider,
        body: String,
        now: Long,
        source: CatalogSource = CatalogSource.PROVIDER_API,
        sourceUrl: String? = null,
    ): List<ProviderModelDescriptor> = runCatching {
        val root = JSONObject(body)
        val data = root.optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val id = item.optString("id").trim().takeIf(String::isNotBlank) ?: continue
                val type = item.optString("type").trim()
                if (type.isNotBlank() && type.lowercase() !in setOf("model", "chat", "llm")) continue
                val context = item.optIntOrNull("context_length") ?: item.optIntOrNull("context_window")
                val supported = item.optJSONArray("supported_parameters")
                val capabilities = capabilitiesFor(id, supported, item)
                add(descriptor(
                    providerId, provider, id, context, capabilities, now, source, sourceUrl,
                    verifiedCapabilities = supportedCapabilityEvidence(supported),
                ))
            }
        }
    }.getOrDefault(emptyList())

    fun anthropic(body: String, now: Long): List<ProviderModelDescriptor> = runCatching {
        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val id = item.optString("id").trim().takeIf(String::isNotBlank) ?: continue
                val context = item.optIntOrNull("context_window")
                add(descriptor("anthropic", CloudProvider.ANTHROPIC, id, context,
                    setOf(ModelCapability.CHAT), now, CatalogSource.PROVIDER_API,
                    "https://api.anthropic.com/v1/models"))
            }
        }
    }.getOrDefault(emptyList())

    fun gemini(body: String, now: Long): List<ProviderModelDescriptor> = runCatching {
        val data = JSONObject(body).optJSONArray("models") ?: JSONArray()
        buildList {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val raw = item.optString("name").trim()
                val id = raw.removePrefix("models/").takeIf(String::isNotBlank) ?: continue
                val methods = item.optJSONArray("supportedGenerationMethods")
                // Absence is common on compatible endpoints and is not evidence
                // of rejection; an explicit list that omits generateContent is.
                if (methods != null && !methods.containsValue("generateContent")) continue
                val capabilities = buildSet {
                    add(ModelCapability.CHAT)
                    if ((item.optIntOrNull("inputTokenLimit") ?: 0) >= 32_000) add(ModelCapability.LONG_CONTEXT)
                }
                if (capabilities.isEmpty()) continue
                add(descriptor("gemini", CloudProvider.GEMINI, id,
                    item.optIntOrNull("inputTokenLimit"), capabilities, now,
                    CatalogSource.PROVIDER_API,
                    "https://generativelanguage.googleapis.com/v1beta/models",
                    verifiedCapabilities = capabilities))
            }
        }
    }.getOrDefault(emptyList())

    fun openRouter(body: String, now: Long): List<ProviderModelDescriptor> = runCatching {
        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
        buildList {
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val id = item.optString("id").trim().takeIf(String::isNotBlank) ?: continue
                val pricing = parseOpenRouterPricing(item.optJSONObject("pricing"), now)
                val supported = item.optJSONArray("supported_parameters")
                val caps = capabilitiesFor(id, supported, item)
                add(descriptor("openrouter", CloudProvider.OPENROUTER, id,
                    item.optIntOrNull("context_length"), caps, now,
                    CatalogSource.OPENROUTER_API, "https://openrouter.ai/api/v1/models", pricing,
                    supportedCapabilityEvidence(supported)))
            }
        }
    }.getOrDefault(emptyList())

    private fun descriptor(
        providerId: String,
        provider: CloudProvider,
        id: String,
        context: Int?,
        capabilities: Set<ModelCapability>,
        now: Long,
        source: CatalogSource,
        sourceUrl: String?,
        pricing: ModelPricing = ModelPricing(),
        verifiedCapabilities: Set<ModelCapability> = setOf(ModelCapability.CHAT),
    ) = ProviderModelDescriptor(
        identity = "$providerId:$id",
        providerId = providerId,
        provider = provider,
        modelId = id,
        displayName = id,
        capabilities = capabilities,
        verifiedCapabilities = verifiedCapabilities,
        contextTokens = context,
        pricing = if (pricing.sourceUrl == null && pricing.status == PriceStatus.UNKNOWN) pricing.copy(sourceUrl = sourceUrl) else pricing,
        lifecycle = if (id.contains("deprecated", true) || id.contains("retired", true)) ModelLifecycle.DEPRECATED else ModelLifecycle.ACTIVE,
        availability = ModelAvailability.AVAILABLE,
        discoveredAt = now,
        source = source,
    )

    private fun capabilitiesFor(id: String, supported: JSONArray?, item: JSONObject): Set<ModelCapability> = buildSet {
        add(ModelCapability.CHAT)
        val values = buildSet { if (supported != null) for (i in 0 until supported.length()) add(supported.optString(i).lowercase()) }
        if ("tools" in values || "tool_choice" in values) {
            add(ModelCapability.TOOLS)
        }
        if ("response_format" in values) add(ModelCapability.JSON)
        val context = item.optIntOrNull("context_length") ?: 0
        if (context >= 32_000) add(ModelCapability.LONG_CONTEXT)
    }

    /** A present supported_parameters array is an explicit allow-list, even when empty. */
    private fun supportedCapabilityEvidence(supported: JSONArray?): Set<ModelCapability> = buildSet {
        add(ModelCapability.CHAT)
        if (supported != null) {
            val values = buildSet { for (i in 0 until supported.length()) add(supported.optString(i).lowercase()) }
            if ("tools" in values || "tool_choice" in values) add(ModelCapability.TOOLS)
            if ("response_format" in values) add(ModelCapability.JSON)
        }
    }

    private fun parseOpenRouterPricing(obj: JSONObject?, now: Long): ModelPricing {
        if (obj == null) return ModelPricing(observedAt = now, sourceUrl = "https://openrouter.ai/models")
        val input = obj.optDoubleOrNull("prompt")?.times(1_000_000)
        val output = obj.optDoubleOrNull("completion")?.times(1_000_000)
        if (input == null || output == null) return ModelPricing(observedAt = now, sourceUrl = "https://openrouter.ai/models")
        val free = input == 0.0 && output == 0.0
        return ModelPricing(
            status = if (free) PriceStatus.FREE else PriceStatus.PAID,
            inputPerMillionUsd = input,
            outputPerMillionUsd = output,
            sourceUrl = "https://openrouter.ai/models",
            observedAt = now,
        )
    }

    private fun JSONArray?.containsValue(value: String): Boolean = this?.let { array ->
        (0 until array.length()).any { array.optString(it).equals(value, true) }
    } ?: false

    private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) optInt(key).takeIf { it > 0 } else null
    private fun JSONObject.optDoubleOrNull(key: String): Double? = if (has(key) && !isNull(key)) optDouble(key).takeIf { it.isFinite() && it >= 0.0 } else null
}
