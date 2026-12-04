package com.airi.assistant.memory.entity

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive

/**
 * A structured, ordered transcript item. Message parts are presentation data only:
 * approvals, tools, trace entries and artifacts keep their existing durable owners.
 */
sealed interface ChatMessagePart {
    val id: String
    val order: Int
}

data class TextMessagePart(
    override val id: String,
    override val order: Int,
    val text: String,
) : ChatMessagePart

data class TraceMessagePart(
    override val id: String,
    override val order: Int,
    val executionId: String,
    val summary: String,
    val taskId: String? = null,
    val runId: String? = null,
) : ChatMessagePart

data class ToolMessagePart(
    override val id: String,
    override val order: Int,
    val toolName: String,
    val step: Int,
    val outputAvailable: Boolean = true,
) : ChatMessagePart

data class ApprovalMessagePart(
    override val id: String,
    override val order: Int,
    val approvalId: String,
    val status: String,
    val safeSummary: String,
) : ChatMessagePart

data class ArtifactMessagePart(
    override val id: String,
    override val order: Int,
    val artifactId: String,
    val displayName: String,
    val mediaType: String,
    val contentHash: String? = null,
) : ChatMessagePart

data class GenUiMessagePart(
    override val id: String,
    override val order: Int,
    val schemaVersion: Int,
    val sourceMessageId: String,
    val sourceTaskId: String,
    val sourceRunId: String,
    val documentReference: String? = null,
    val sourceExecutionId: String? = null,
) : ChatMessagePart

data class ErrorMessagePart(
    override val id: String,
    override val order: Int,
    val code: String,
    val safeMessage: String,
    val retryable: Boolean,
    val needsUserAction: Boolean,
) : ChatMessagePart

data class FinalMessagePart(
    override val id: String,
    override val order: Int,
    val text: String,
    val verified: Boolean = false,
) : ChatMessagePart

/** Stable versioned JSON codec; unknown/malformed documents fall back to the legacy text column. */
object ChatMessagePartsCodec {
    const val CURRENT_SCHEMA_VERSION = 1
    private const val TYPE_TEXT = "text"
    private const val TYPE_TRACE = "trace"
    private const val TYPE_TOOL = "tool"
    private const val TYPE_APPROVAL = "approval"
    private const val TYPE_ARTIFACT = "artifact"
    private const val TYPE_GENUI = "genui"
    private const val TYPE_ERROR = "error"
    private const val TYPE_FINAL = "final"

    fun encode(parts: List<ChatMessagePart>): String {
        val ordered = validateAndOrder(parts)
        val root = JsonObject().apply {
            addProperty("schemaVersion", CURRENT_SCHEMA_VERSION)
            add("parts", JsonArray().also { array -> ordered.forEach { array.add(it.toJson()) } })
        }
        return root.toString()
    }

    fun decode(json: String): List<ChatMessagePart> {
        val root = JsonParser.parseString(json).asJsonObject
        require(root.get("schemaVersion")?.asInt == CURRENT_SCHEMA_VERSION) { "Unsupported message-parts schema" }
        val array = root.getAsJsonArray("parts") ?: error("Missing parts array")
        val parts = array.map { element -> element.asJsonObject.toPart() }
        return validateAndOrder(parts)
    }

    /** Old Room rows have no partsJson; malformed or unknown versions preserve the old content. */
    fun decodeOrLegacy(json: String?, legacyText: String, legacyId: String = "legacy-text"): List<ChatMessagePart> {
        val decoded = json?.takeIf(String::isNotBlank)?.let { runCatching { decode(it) }.getOrNull() }
        return decoded?.takeIf { it.isNotEmpty() }
            ?: listOf(TextMessagePart(id = legacyId, order = 0, text = legacyText))
    }

    /** This projection intentionally contains only message prose; tools/trace remain separately rendered. */
    fun textForRenderer(parts: List<ChatMessagePart>, legacyText: String): String {
        val typedText = validateAndOrder(parts).mapNotNull { part ->
            when (part) {
                is TextMessagePart -> part.text
                is FinalMessagePart -> part.text
                else -> null
            }
        }.filter(String::isNotEmpty).joinToString(separator = "")
        // Keep renderer, clipboard, and share payload identical to the current text contract.
        return typedText.takeIf { it == legacyText } ?: legacyText
    }

    private fun validateAndOrder(parts: List<ChatMessagePart>): List<ChatMessagePart> {
        require(parts.all { it.id.isNotBlank() && it.order >= 0 }) { "Message parts need stable IDs and non-negative order" }
        require(parts.map { it.id }.distinct().size == parts.size) { "Message part IDs must be unique" }
        require(parts.map { it.order }.distinct().size == parts.size) { "Message part order values must be unique" }
        return parts.withIndex().sortedWith(compareBy<IndexedValue<ChatMessagePart>> { it.value.order }.thenBy { it.index })
            .map { it.value }
    }

    private fun ChatMessagePart.toJson(): JsonObject = JsonObject().apply {
        addProperty("id", id)
        addProperty("order", order)
        when (this@toJson) {
            is TextMessagePart -> {
                addProperty("type", TYPE_TEXT)
                addProperty("text", text)
            }
            is TraceMessagePart -> {
                addProperty("type", TYPE_TRACE)
                addProperty("executionId", executionId)
                addProperty("summary", summary)
                addNullable("taskId", taskId)
                addNullable("runId", runId)
            }
            is ToolMessagePart -> {
                addProperty("type", TYPE_TOOL)
                addProperty("toolName", toolName)
                addProperty("step", step)
                addProperty("outputAvailable", outputAvailable)
            }
            is ApprovalMessagePart -> {
                addProperty("type", TYPE_APPROVAL)
                addProperty("approvalId", approvalId)
                addProperty("status", status)
                addProperty("safeSummary", safeSummary)
            }
            is ArtifactMessagePart -> {
                addProperty("type", TYPE_ARTIFACT)
                addProperty("artifactId", artifactId)
                addProperty("displayName", displayName)
                addProperty("mediaType", mediaType)
                addNullable("contentHash", contentHash)
            }
            is GenUiMessagePart -> {
                addProperty("type", TYPE_GENUI)
                addProperty("schemaVersion", schemaVersion)
                addProperty("sourceMessageId", sourceMessageId)
                addProperty("sourceTaskId", sourceTaskId)
                addProperty("sourceRunId", sourceRunId)
                addNullable("documentReference", documentReference)
                addNullable("sourceExecutionId", sourceExecutionId)
            }
            is ErrorMessagePart -> {
                addProperty("type", TYPE_ERROR)
                addProperty("code", code)
                addProperty("safeMessage", safeMessage)
                addProperty("retryable", retryable)
                addProperty("needsUserAction", needsUserAction)
            }
            is FinalMessagePart -> {
                addProperty("type", TYPE_FINAL)
                addProperty("text", text)
                addProperty("verified", verified)
            }
        }
    }

    private fun JsonObject.toPart(): ChatMessagePart {
        val id = requiredString("id")
        val order = requiredInt("order")
        return when (requiredString("type")) {
            TYPE_TEXT -> TextMessagePart(id, order, requiredString("text"))
            TYPE_TRACE -> TraceMessagePart(
                id, order, requiredString("executionId"), requiredString("summary"),
                optionalString("taskId"), optionalString("runId"),
            )
            TYPE_TOOL -> ToolMessagePart(
                id, order, requiredString("toolName"), requiredInt("step"), optionalBoolean("outputAvailable") ?: true,
            )
            TYPE_APPROVAL -> ApprovalMessagePart(
                id, order, requiredString("approvalId"), requiredString("status"), requiredString("safeSummary"),
            )
            TYPE_ARTIFACT -> ArtifactMessagePart(
                id, order, requiredString("artifactId"), requiredString("displayName"),
                requiredString("mediaType"), optionalString("contentHash"),
            )
            TYPE_GENUI -> GenUiMessagePart(
                id, order, requiredInt("schemaVersion"), requiredString("sourceMessageId"),
                requiredString("sourceTaskId"), requiredString("sourceRunId"), optionalString("documentReference"),
                optionalString("sourceExecutionId"),
            )
            TYPE_ERROR -> ErrorMessagePart(
                id, order, requiredString("code"), requiredString("safeMessage"),
                optionalBoolean("retryable") ?: false, optionalBoolean("needsUserAction") ?: false,
            )
            TYPE_FINAL -> FinalMessagePart(
                id, order, requiredString("text"), optionalBoolean("verified") ?: false,
            )
            else -> error("Unknown message part type")
        }
    }

    private fun JsonObject.requiredString(name: String): String =
        get(name)?.takeUnless { it.isJsonNull }?.asString ?: error("Missing message part field: $name")

    private fun JsonObject.requiredInt(name: String): Int =
        get(name)?.takeUnless { it.isJsonNull }?.asInt ?: error("Missing message part field: $name")

    private fun JsonObject.optionalString(name: String): String? =
        get(name)?.takeUnless { it.isJsonNull }?.asString

    private fun JsonObject.optionalBoolean(name: String): Boolean? =
        get(name)?.takeUnless { it.isJsonNull }?.asBoolean

    private fun JsonObject.addNullable(name: String, value: String?) {
        if (value == null) add(name, com.google.gson.JsonNull.INSTANCE) else add(name, JsonPrimitive(value))
    }
}
