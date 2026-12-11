package com.airi.assistant.memory.entity

import com.google.gson.GsonBuilder
/** Durable, non-content execution evidence attached to an assistant turn. */
data class ChatTurnMetadata(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val sessionId: String? = null,
    val taskId: String? = null,
    /** Canonical name; [runId] remains for decoding legacy rows. */
    val taskRunId: String? = null,
    val runId: String? = null,
    val traceId: String? = null,
    val executionId: String? = null,
    val executionMode: String? = null,
    val taskStateVersion: Long? = null,
    val checkpointId: String? = null,
    val requestedProvider: String? = null,
    val requestedModel: String? = null,
    val resolvedProvider: String? = null,
    val resolvedModel: String? = null,
    val fallbackReason: String? = null,
    val ragSource: String = "none",
    val ragFallback: Boolean = false,
    val ragResultCount: Int = 0,
    val ragChars: Int = 0,
    val summaryCoverageThrough: Int = 0,
    val privacyLevel: Int = 0,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
    }
}

/** Versioned codec for durable turn metadata. It never stores prompts, answers, or tool output. */
object ChatTurnMetadataCodec {
    private const val MAX_IDENTIFIER_CHARS = 120
    private const val MAX_REASON_CHARS = 160
    private val gson = GsonBuilder().disableHtmlEscaping().create()

    fun encode(metadata: ChatTurnMetadata): String = gson.toJson(
        metadata.copy(
            schemaVersion = ChatTurnMetadata.CURRENT_SCHEMA_VERSION,
            sessionId = metadata.sessionId?.trim()?.take(MAX_IDENTIFIER_CHARS),
            taskId = metadata.taskId?.trim()?.take(MAX_IDENTIFIER_CHARS),
            taskRunId = metadata.taskRunId?.trim()?.take(MAX_IDENTIFIER_CHARS),
            runId = metadata.runId?.trim()?.take(MAX_IDENTIFIER_CHARS),
            traceId = metadata.traceId?.trim()?.take(MAX_IDENTIFIER_CHARS),
            executionId = metadata.executionId?.trim()?.take(MAX_IDENTIFIER_CHARS),
            executionMode = metadata.executionMode?.trim()?.take(16),
            taskStateVersion = metadata.taskStateVersion?.coerceAtLeast(0L),
            checkpointId = metadata.checkpointId?.trim()?.take(MAX_IDENTIFIER_CHARS),
            requestedProvider = metadata.requestedProvider?.trim()?.take(MAX_IDENTIFIER_CHARS),
            requestedModel = metadata.requestedModel?.trim()?.take(MAX_IDENTIFIER_CHARS),
            resolvedProvider = metadata.resolvedProvider?.trim()?.take(MAX_IDENTIFIER_CHARS),
            resolvedModel = metadata.resolvedModel?.trim()?.take(MAX_IDENTIFIER_CHARS),
            fallbackReason = metadata.fallbackReason?.trim()?.take(MAX_REASON_CHARS),
            ragSource = metadata.ragSource.trim().take(48),
            ragResultCount = metadata.ragResultCount.coerceAtLeast(0),
            ragChars = metadata.ragChars.coerceAtLeast(0),
            summaryCoverageThrough = metadata.summaryCoverageThrough.coerceAtLeast(0),
            privacyLevel = metadata.privacyLevel.coerceIn(0, 3),
        )
    )

    fun decode(json: String?): ChatTurnMetadata? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            gson.fromJson(json, ChatTurnMetadata::class.java)
                ?.takeIf { it.schemaVersion in 1..ChatTurnMetadata.CURRENT_SCHEMA_VERSION }
        }.getOrNull()
    }
}
