package com.airi.assistant.ui.generative

import org.json.JSONArray
import org.json.JSONObject

/**
 * Provider-neutral boundary for GenUI responses.
 *
 * Adapters may return a fenced AIRI document, raw JSON, or a common provider
 * envelope. The renderer only receives the canonical, compiler-validated form.
 */
object GenerativeUiNormalization {
    enum class SourceFormat { AIRI_FENCE, JSON_FENCE, RAW_JSON, PROVIDER_ENVELOPE }

    data class CanonicalGenerativeUiDocument(
        val compiled: CompiledGenerativeUi,
        val sourceFormat: SourceFormat,
        val fencedText: String,
    )

    sealed interface Result {
        data class Accepted(val value: CanonicalGenerativeUiDocument) : Result
        data class Rejected(val reason: GenerativeUiRejectReason) : Result
    }

    fun normalize(response: String): Result {
        val candidate = extractCandidate(response.trim()) ?: return Result.Rejected(GenerativeUiRejectReason.NO_FENCE)
        val fenced = "```airi-ui\n${candidate.json}\n```"
        return when (val compiled = GenerativeUiCompiler.compileDetailed(fenced)) {
            is GenerativeUiCompileResult.Accepted -> Result.Accepted(
                CanonicalGenerativeUiDocument(compiled.value, candidate.format, fenced),
            )
            is GenerativeUiCompileResult.Rejected -> Result.Rejected(compiled.reason)
        }
    }

    private data class Candidate(val json: String, val format: SourceFormat)

    private fun extractCandidate(raw: String): Candidate? {
        if (raw.startsWith("```airi-ui")) {
            val body = raw.removePrefix("```airi-ui").removeSuffix("```").trim()
            return body.takeIf { it.startsWith("{") && it.endsWith("}") }
                ?.let { Candidate(it, SourceFormat.AIRI_FENCE) }
        }
        if (raw.startsWith("```") && raw.endsWith("```")) {
            val newline = raw.indexOf('\n')
            if (newline <= 0) return null
            val language = raw.substring(3, newline).trim().lowercase()
            if (language !in setOf("json", "application/json")) return null
            return raw.substring(newline + 1, raw.length - 3).trim()
                .takeIf { it.startsWith("{") && it.endsWith("}") }
                ?.let { Candidate(it, SourceFormat.JSON_FENCE) }
        }
        if (raw.startsWith("{")) {
            if (runCatching { JSONObject(raw).has("blocks") }.getOrDefault(false)) {
                return Candidate(raw, SourceFormat.RAW_JSON)
            }
            extractEnvelopeText(JSONObject(raw))?.let { nested ->
                extractCandidate(nested)?.let { return it.copy(format = SourceFormat.PROVIDER_ENVELOPE) }
            }
        }
        return null
    }

    private fun extractEnvelopeText(objectValue: JSONObject): String? {
        val directKeys = listOf("output_text", "text", "content", "response", "output", "parts", "candidates")
        for (key in directKeys) {
            val value = objectValue.opt(key)
            when (value) {
                is String -> if (value.isNotBlank()) return value
                is JSONObject -> extractEnvelopeText(value)?.let { return it }
                is JSONArray -> {
                    for (index in 0 until value.length()) {
                        val item = value.opt(index)
                        when (item) {
                            is String -> if (item.isNotBlank()) return item
                            is JSONObject -> extractEnvelopeText(item)?.let { return it }
                        }
                    }
                }
            }
        }
        return null
    }
}
