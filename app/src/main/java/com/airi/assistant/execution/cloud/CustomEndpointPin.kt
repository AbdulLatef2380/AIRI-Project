package com.airi.assistant.execution.cloud

/**
 * Binds one chat turn to the custom (OpenAI-compatible) server that was active when the request was admitted.
 *
 * Adapters used to read `RemoteModelRegistry.getActive()` every time a request was built, so switching the
 * active server while a multi-step turn was running could send a later step, with the earlier conversation,
 * to a different server. The pin is taken once at dispatch and consulted by [CloudAdapterFactory]; it is
 * cleared when the turn finishes. It only applies to requests for the same model id it was taken for.
 */
object CustomEndpointPin {
    private data class Pin(val modelId: String, val serverUrl: String)

    @Volatile
    private var pin: Pin? = null

    fun pin(modelId: String, serverUrl: String) {
        pin = if (serverUrl.isBlank()) null else Pin(modelId, serverUrl)
    }

    fun clear() {
        pin = null
    }

    /** The pinned server URL for [requestedModelId], or null when this request is not pinned. */
    fun serverUrlFor(requestedModelId: String): String? =
        pin?.takeIf { it.modelId == requestedModelId }?.serverUrl
}
