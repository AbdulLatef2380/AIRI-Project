package com.airi.assistant.ui.generative

import com.airi.assistant.memory.entity.ChatMessagePart
import com.airi.assistant.memory.entity.GenUiMessagePart

/**
 * Validates a persisted GenUI marker before presenting its source message.
 * Legacy messages without a typed marker remain eligible for the historical
 * text-parse path; once a marker exists, it must be unique and match the exact
 * message/task/run/schema being rendered.
 */
object GenerativeUiMessageProjectionPolicy {
    fun mayPresent(
        parts: List<ChatMessagePart>,
        compiled: CompiledGenerativeUi,
        messageId: String,
        taskId: String,
        runId: String,
        executionId: String? = null,
    ): Boolean {
        val projections = parts.filterIsInstance<GenUiMessagePart>()
        if (projections.isEmpty()) return true
        if (projections.size != 1) return false
        val projection = projections.single()
        return projection.schemaVersion == compiled.document.version &&
            projection.sourceMessageId == messageId &&
            projection.sourceTaskId == taskId &&
            projection.sourceRunId == runId &&
            (executionId.isNullOrBlank() || projection.sourceExecutionId == executionId)
    }
}
