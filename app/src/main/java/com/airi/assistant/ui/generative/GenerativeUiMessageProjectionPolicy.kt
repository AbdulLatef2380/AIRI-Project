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
    enum class RejectionReason {
        ACCEPTED, NO_TYPED_PROJECTION, MULTIPLE_TYPED_PROJECTIONS, INVALID_SCHEMA,
        MESSAGE_MISMATCH, TASK_MISMATCH, RUN_MISMATCH, EXECUTION_MISMATCH,
    }

    data class Decision(val accepted: Boolean, val reason: RejectionReason)

    fun evaluate(
        parts: List<ChatMessagePart>, compiled: CompiledGenerativeUi, messageId: String,
        taskId: String, runId: String, executionId: String? = null,
    ): Decision {
        val projections = parts.filterIsInstance<GenUiMessagePart>()
        if (projections.isEmpty()) return Decision(true, RejectionReason.NO_TYPED_PROJECTION)
        if (projections.size != 1) return Decision(false, RejectionReason.MULTIPLE_TYPED_PROJECTIONS)
        val projection = projections.single()
        if (projection.schemaVersion != compiled.document.version) return Decision(false, RejectionReason.INVALID_SCHEMA)
        if (projection.sourceMessageId != messageId) return Decision(false, RejectionReason.MESSAGE_MISMATCH)
        if (projection.sourceTaskId != taskId) return Decision(false, RejectionReason.TASK_MISMATCH)
        if (projection.sourceRunId != runId) return Decision(false, RejectionReason.RUN_MISMATCH)
        if (!executionId.isNullOrBlank() && projection.sourceExecutionId != executionId) {
            return Decision(false, RejectionReason.EXECUTION_MISMATCH)
        }
        return Decision(true, RejectionReason.ACCEPTED)
    }

    fun mayPresent(
        parts: List<ChatMessagePart>,
        compiled: CompiledGenerativeUi,
        messageId: String,
        taskId: String,
        runId: String,
        executionId: String? = null,
    ): Boolean = evaluate(parts, compiled, messageId, taskId, runId, executionId).accepted
}
