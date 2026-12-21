package com.airi.assistant.execution.backend

/**
 * Pure rule for binding a request to the loaded local model.
 *
 * Mismatch handling already existed, but only when the request carried a model id: a blank id skipped the
 * check entirely, so a user-facing generation could run on whatever model happened to be loaded. Paths that
 * admit user requests ([PINNED_SESSION_TAGS]) must now carry the id they were admitted with.
 */
internal object LocalModelBinding {
    val PINNED_SESSION_TAGS = setOf("agent_loop", "genui_repair")

    const val MISMATCH = "model_mismatch"
    const val MISSING_BINDING = "model_binding_missing"

    /** Returns an error code when the request must not run on [loadedModelId], or null when it may. */
    fun violation(requestedModelId: String, loadedModelId: String, sessionTag: String): String? = when {
        requestedModelId.isNotBlank() && requestedModelId != loadedModelId -> MISMATCH
        requestedModelId.isBlank() && sessionTag in PINNED_SESSION_TAGS -> MISSING_BINDING
        else -> null
    }

    fun userMessage(code: String): String = when (code) {
        MISSING_BINDING -> "The request was not bound to a model; select the model again and retry."
        else -> "Selected model is not loaded; reload the selected model before retrying."
    }
}
