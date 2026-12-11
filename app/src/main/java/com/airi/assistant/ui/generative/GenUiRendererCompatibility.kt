package com.airi.assistant.ui.generative

/**
 * Compatibility gate for durable GenUI documents. Unknown renderer/schema
 * versions are rejected before rendering; the caller can then show the source
 * assistant text instead of crashing or interpreting an old component tree.
 */
object GenUiRendererCompatibility {
    const val CURRENT_RENDERER_VERSION = "airi-renderer-v1"
    const val CURRENT_SCHEMA_VERSION = 1
    private val SUPPORTED_RENDERERS = setOf(CURRENT_RENDERER_VERSION, "renderer-1")

    sealed interface Result {
        data object Compatible : Result
        data class LegacyFallback(val reason: String) : Result
    }

    fun check(document: GenUiDocument): Result {
        if (document.schemaVersion != CURRENT_SCHEMA_VERSION) {
            return Result.LegacyFallback("unsupported_schema_version")
        }
        if (document.rendererVersion !in SUPPORTED_RENDERERS) {
            return Result.LegacyFallback("unsupported_renderer_version")
        }
        return Result.Compatible
    }
}
