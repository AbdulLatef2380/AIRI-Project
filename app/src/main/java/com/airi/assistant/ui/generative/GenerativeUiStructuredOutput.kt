package com.airi.assistant.ui.generative

import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.Capability
import com.airi.assistant.execution.ModelCapabilityEngine
import com.airi.assistant.execution.ModelCapabilityDescriptor
import com.airi.assistant.execution.cloud.OpenRouterModelRegistry

/** Provider-neutral schema for the native render_ui document. */
object GenerativeUiStructuredOutput {
    val SPEC: ExecutionRequest.StructuredOutputSpec = ExecutionRequest.StructuredOutputSpec(
        name = "airi_ui_document",
        // Native providers and the canonical compiler must enforce the same
        // top-level contract. The compiler remains authoritative for the
        // block-specific payload, while strict mode prevents provider adapters
        // from silently accepting an unrelated document shape.
        strict = true,
        schemaJson = """
        {
          "type":"object",
          "required":["version","blocks"],
          "properties":{
            "version":{"type":"integer","enum":[1]},
            "title":{"type":"string"},
            "description":{"type":"string"},
            "blocks":{
              "type":"array","minItems":1,"maxItems":8,
              "items":{
                "type":"object",
                "required":["type","id"],
                "properties":{
                  "type":{"type":"string","enum":[${GenerativeUiComponentCatalog.wireIds.joinToString(",") { "\"$it\"" }}]},
                  "id":{"type":"string","pattern":"^[A-Za-z0-9_-]{1,${GenerativeUiLimits.MAX_ID_CHARS}}$"}
                }
              }
            }
          }
        }
        """.trimIndent(),
    )

    /**
     * Capability-first admission for a configured model. Provider names are not
     * evidence of structured-output support: custom endpoints and OpenRouter
     * models can expose the same capability, while a provider adapter can lack it.
     */
    fun supportsModel(descriptor: ModelCapabilityDescriptor): Boolean {
        // Tool calling is not evidence that a provider can honor AIRI's
        // structured-output contract. Only explicit model capability evidence
        // may admit the generative UI route.
        return descriptor.isReady(Capability.STRUCTURED_OUTPUT) ||
            descriptor.isReady(Capability.JSON_OUTPUT)
    }

    /** Capability-first lookup for call sites that have model identity but no cached descriptor. */
    fun supportsModel(providerId: String, modelId: String): Boolean {
        val descriptor = ModelCapabilityEngine.fromProvider(providerId, modelId)
        if (supportsModel(descriptor)) return true
        // OpenRouter is a transport, not a capability. Its live model catalog is
        // the only provider-specific evidence accepted at this boundary.
        return providerId.equals("openrouter", ignoreCase = true) &&
            modelId in OpenRouterModelRegistry.structuredOutputCapableSnapshot()
    }

    /**
     * Legacy boundary retained for source compatibility. Provider identity alone
     * is deliberately never evidence of GenUI compatibility.
     */
    @Deprecated("Pass ModelCapabilityDescriptor when available")
    fun supportedProvider(providerId: String): Boolean = false

    /** Converts a provider's native JSON response into AIRI's canonical renderable form. */
    fun toFence(response: String): String? {
        val raw = response.trim()
        val json = when {
            raw.startsWith("```") && raw.endsWith("```") -> {
                val firstLineEnd = raw.indexOf('\n')
                if (firstLineEnd <= 0) return null
                val language = raw.substring(3, firstLineEnd).trim().lowercase()
                if (language !in setOf("json", "application/json")) return null
                raw.substring(firstLineEnd + 1, raw.length - 3).trim()
            }
            else -> raw
        }
        if (!json.startsWith("{") || !json.endsWith("}")) return null
        val candidate = "```airi-ui\n$json\n```"
        return when (GenerativeUiCompiler.compileDetailed(candidate)) {
            is GenerativeUiCompileResult.Accepted -> candidate
            is GenerativeUiCompileResult.Rejected -> null
        }
    }
}
