package com.airi.assistant.execution

import com.airi.assistant.ai.QueryType

/**
 * Unified request object passed through the execution layer.
 *
 * @param conversationHistory  Prior turns for stateless REST providers (Gemini, OpenAI,
 *                             Anthropic). Each entry is (role, content) where role is
 *                             "user" or "assistant". The current [prompt] is always the
 *                             final user turn — adapters must not duplicate it.
 *                             Local llama.cpp ignores this field; it uses KV-cache
 *                             session reuse instead. [localPrompt] is the complete
 *                             prompt for that local inference path.
 */
data class ExecutionRequest(
    val prompt:                   String,
    val systemPrompt:             String     = "",
    val maxTokens:                Int        = 512,
    val temperature:              Float      = 0.8f,
    val queryType:                QueryType  = QueryType.UNKNOWN,
    val requiresStreaming:        Boolean    = true,
    val requiresVision:           Boolean    = false,
    val requiresToolCalling:      Boolean    = false,
    val requiresLongContext:      Boolean    = false,
    val requiresOffline:          Boolean    = false,
    val requiresStructuredOutput: Boolean    = false,
    val estimatedPromptTokens:    Int        = 0,
    val sessionTag:               String     = "",
    /** Stable provider identity captured when the execution was admitted. */
    val requestedProviderId:      String     = "",
    /** Stable model identity captured when the execution was admitted. */
    val requestedModelId:         String     = "",
    /** Identity resolved for the selected execution target, never user-facing input. */
    val resolvedProviderId:       String     = "",
    /** Model identifier actually selected for the resolved target. */
    val resolvedModelId:          String     = "",
    val conversationHistory:      List<ConversationTurn> = emptyList(),
    /** Full per-request text for local inference; cloud adapters must use prompt + history. */
    val localPrompt:              String     = "",
    /** Inline image parts for providers that support vision (base64, no file paths). */
    val imageParts:               List<ImagePart> = emptyList(),
    /** Native inline binary parts for providers whose wire protocol supports them. */
    val inlineDataParts:          List<InlineDataPart> = emptyList(),
    /** Optional metadata-only trace for proving attachment delivery. */
    val attachmentTrace:          AttachmentDeliveryTrace? = null,
    /** Provider-neutral tool declarations. Adapters translate these to their native wire format. */
    val toolDefinitions:          List<ToolDefinition> = emptyList(),
    /** Optional provider-neutral final-response JSON Schema. */
    val structuredOutput:         StructuredOutputSpec? = null,
    /**
     * Whether the model may answer in plain text. REQUIRED forces a tool call on this turn
     * (OpenAI `tool_choice:"required"`, Anthropic `{"type":"any"}`, Gemini mode `ANY`); NONE forbids
     * tool calls on this turn; SPECIFIC forces the tool named in [toolChoiceName]. It only has an
     * effect when [toolDefinitions] is not empty. Local text-protocol backends ignore it.
     */
    val toolChoice:               ToolChoice = ToolChoice.AUTO,
    /** The tool forced when [toolChoice] is SPECIFIC; ignored otherwise. */
    val toolChoiceName:           String = "",
    /** Correlation identity; generated at the request boundary and preserved downstream. */
    val identity:                 ExecutionIdentity? = null,
    /** Cooperative cancellation shared by adapters and tool runtimes. */
    val cancellationToken:        CancellationToken = CancellationToken.NONE,
    /** Told the arguments of a tool call while a provider is still streaming them. Display only. */
    val onToolDraft:              ((toolName: String, argumentsJson: String) -> Unit)? = null,
    /** Explicit privacy/routing boundary for this request. */
    val allowCloud:               Boolean    = true,
    /** A backend switch is unsafe while an external operation has unknown outcome. */
    val externalOperationInFlight: Boolean   = false,
    /** Backend that owns the unresolved external operation, when known. */
    val activeBackendId:          String     = "",
    /** The caller requires a backend that can preserve continuation identity. */
    val requiresResumableExecution: Boolean = false,
    /** Disable model fallback for an explicitly isolated execution. */
    val allowBackendFallback:      Boolean   = true,
    /** Optional provider-aware media-token estimate; null retains conservative legacy estimation. */
    val estimatedMultimodalTokens: Int?      = null,
) {
    enum class ToolChoice { AUTO, REQUIRED, NONE, SPECIFIC }

    data class ToolDefinition(
        val name: String,
        val description: String,
        val parameters: List<ToolParameter> = emptyList(),
    )

    data class ToolParameter(
        val name: String,
        val type: String,
        val description: String = "",
        val required: Boolean = true,
        val enumValues: List<String> = emptyList(),
        /** Schema for each array element, when [type] is array. */
        val items: ToolParameter? = null,
        /** Named child properties, when [type] is object. */
        val properties: List<ToolParameter> = emptyList(),
    )

    /**
     * Schema for the model's final text response, not a tool input schema.
     * [schemaJson] is a bounded JSON object generated by AIRI and translated by
     * each cloud adapter; it must not contain credentials, prompts, or payloads.
     */
    data class StructuredOutputSpec(
        val name: String,
        val schemaJson: String,
        val strict: Boolean = true,
    ) {
        fun isUsable(): Boolean = name.matches(NAME_PATTERN) &&
            schemaJson.length in 2..MAX_SCHEMA_CHARS &&
            schemaJson.trimStart().startsWith("{") &&
            schemaJson.trimEnd().endsWith("}")

        companion object {
            private val NAME_PATTERN = Regex("[A-Za-z0-9_-]{1,64}")
            private const val MAX_SCHEMA_CHARS = 32_768
        }
    }

    data class ConversationTurn(
        val role: String,
        val content: String,
        val kind: String = "text",
        val toolName: String = "",
        val toolCallId: String = "",
    )
    data class ImagePart(
        val mimeType: String,
        val base64Data: String,
        val attachmentId: String = "",
    )
    data class InlineDataPart(
        val mimeType: String,
        val base64Data: String,
        val fileName: String = "",
        val attachmentId: String = "",
    )

    val estimatedTotalTokens: Int get() = estimatedPromptTokens + maxTokens

    /**
     * True when this request carries user-sendable content through either the
     * text channel or a native multimodal channel. A blank prompt is valid for
     * attachment-only turns; an actually empty request is not.
     */
    fun hasSendableContent(): Boolean = prompt.isNotBlank() ||
        localPrompt.isNotBlank() ||
        imageParts.any { it.mimeType.isNotBlank() && it.base64Data.isNotBlank() } ||
        inlineDataParts.any { it.mimeType.isNotBlank() && it.base64Data.isNotBlank() }

    fun sendableContentError(): String? = if (hasSendableContent()) null
        else "Request must contain text or at least one non-empty attachment."

    /** Ensures every request entering a backend has a traceable identity. */
    fun withResolvedIdentity(): ExecutionRequest =
        if (identity != null) this else copy(
            identity = ExecutionIdentity(
                sessionId = ChatExecutionIdentityContract.normalizeSessionId(sessionTag),
            )
        )

    val requirementSummary: String get() = buildString {
        append("streaming=$requiresStreaming")
        if (requiresVision)           append(" vision=true")
        if (requiresToolCalling)      append(" tools=true")
        if (requiresLongContext)      append(" longCtx=true")
        if (requiresOffline)          append(" offline=true")
        if (requiresStructuredOutput) append(" structured=true")
        structuredOutput?.let { append(" structuredSchema=${it.name}") }
        if (requestedProviderId.isNotBlank()) append(" provider=$requestedProviderId")
        if (requestedModelId.isNotBlank()) append(" model=$requestedModelId")
        if (resolvedProviderId.isNotBlank()) append(" resolvedProvider=$resolvedProviderId")
        if (resolvedModelId.isNotBlank()) append(" resolvedModel=$resolvedModelId")
        if (externalOperationInFlight) append(" externalOperationInFlight=true")
        if (requiresResumableExecution) append(" resumable=true")
        if (!allowBackendFallback) append(" fallback=disabled")
        if (conversationHistory.isNotEmpty()) append(" history=${conversationHistory.size}")
        if (toolDefinitions.isNotEmpty()) append(" toolDefs=${toolDefinitions.size}")
    }
}
