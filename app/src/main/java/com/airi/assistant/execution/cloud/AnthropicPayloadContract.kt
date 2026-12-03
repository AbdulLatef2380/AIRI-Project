package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.ExecutionRequest

/**
 * Anthropic Messages content-block contract.
 *
 * Native support follows Anthropic's documented Messages blocks: image MIME
 * types use image blocks, while PDF and plain text use document blocks. Office
 * files remain on AIRI's bounded extraction path because Anthropic does not
 * document DOCX/XLSX as base64 document sources.
 */
internal object AnthropicPayloadContract {
    fun attachmentIds(request: ExecutionRequest): List<String> =
        (request.imageParts.map { it.attachmentId } + request.inlineDataParts.map { it.attachmentId })
            .filter { it.isNotBlank() }
            .distinct()

    fun containsNonEmptyContent(request: ExecutionRequest): Boolean =
        (request.imageParts.isNotEmpty() || request.inlineDataParts.isNotEmpty()) &&
            request.imageParts.all {
                it.mimeType.lowercase() in SUPPORTED_IMAGE_MIME_TYPES &&
                    Base64PayloadValidator.isValid(it.base64Data)
            } &&
            request.inlineDataParts.all {
                it.mimeType.lowercase() in SUPPORTED_DOCUMENT_MIME_TYPES &&
                    Base64PayloadValidator.isValid(it.base64Data)
            }

    fun buildRequestBody(request: ExecutionRequest, model: String): String = buildString {
        append("{")
        append("\"model\":${jsonString(model)},")
        append("\"max_tokens\":${request.maxTokens},")
        if (request.systemPrompt.isNotBlank()) {
            append("\"system\":${jsonString(request.systemPrompt)},")
        }
        append("\"messages\":[")
        var needsComma = false
        request.conversationHistory.forEach { turn ->
            if (needsComma) append(",")
            val nativeCall = ToolCallHistoryCodec.parseMarker(turn.content)
            when {
                turn.kind == "tool_result" -> {
                    append("{\"role\":\"user\",\"content\":[{\"type\":\"tool_result\",\"tool_use_id\":")
                    append(jsonString(turn.toolCallId.ifBlank { "call_${turn.toolName}" }))
                    append(",\"content\":${jsonString(turn.content)} }]}")
                }
                turn.role == "assistant" && nativeCall != null -> {
                    val id = nativeCall.id.ifBlank { "call_${nativeCall.name}" }
                    append("{\"role\":\"assistant\",\"content\":[{\"type\":\"tool_use\",\"id\":")
                    append(jsonString(id)).append(",\"name\":")
                    append(jsonString(nativeCall.name)).append(",\"input\":")
                    append(nativeCall.arguments.toString()).append("}]}")
                }
                else -> append("{\"role\":${jsonString(turn.role)},\"content\":${jsonString(turn.content)}}")
            }
            needsComma = true
        }
        if (needsComma) append(",")
        append("{\"role\":\"user\",\"content\":[")
        var hasContent = false
        if (request.prompt.isNotBlank()) {
            append("{\"type\":\"text\",\"text\":${jsonString(request.prompt)}}")
            hasContent = true
        }
        request.imageParts.forEach { image ->
            if (hasContent) append(",")
            append("{\"type\":\"image\",\"source\":{\"type\":\"base64\",\"media_type\":")
            append(jsonString(image.mimeType))
            append(",\"data\":${jsonString(image.base64Data)}}}")
            hasContent = true
        }
        request.inlineDataParts.forEach { file ->
            if (hasContent) append(",")
            if (file.mimeType.equals("text/plain", ignoreCase = true)) {
                append("{\"type\":\"document\",\"source\":{\"type\":\"text\",\"media_type\":\"text/plain\",\"data\":")
                append(jsonString(String(Base64PayloadValidator.decode(file.base64Data)!!, Charsets.UTF_8)))
                append("}}")
            } else {
                append("{\"type\":\"document\",\"source\":{\"type\":\"base64\",\"media_type\":")
                append(jsonString(file.mimeType))
                append(",\"data\":${jsonString(file.base64Data)}}}")
            }
            hasContent = true
        }
        append("]}")
        append("]")
        if (request.toolDefinitions.isNotEmpty()) {
            append(",\"tools\":[")
            request.toolDefinitions.forEachIndexed { index, definition ->
                if (index > 0) append(",")
                append(ToolDefinitionJson.anthropicTool(definition))
            }
            append("]")
            append(ToolChoiceJson.anthropicMember(request.toolChoice, hasTools = true, toolName = request.toolChoiceName))
        }
        request.structuredOutput?.let { spec ->
            append(",")
            append(StructuredOutputJson.anthropic(spec))
        }
        append(",\"stream\":true}")
    }

    private fun jsonString(value: String): String =
        "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\t", "\\t").replace("\r", "\\r")}\""

    private val SUPPORTED_IMAGE_MIME_TYPES = setOf(
        "image/jpeg", "image/png", "image/gif", "image/webp",
    )
    private val SUPPORTED_DOCUMENT_MIME_TYPES = setOf("application/pdf", "text/plain")
}
