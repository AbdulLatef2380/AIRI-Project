package com.airi.assistant.ui.generative

/** Persisted identity supplied by the trusted assistant-message projection. */
data class GenerativeUiActionSourceIdentity(
    val taskId: String?,
    val runId: String?,
    val messageId: String,
    val executionId: String?,
    val isAssistantMessage: Boolean,
)

/** Rejects callbacks whose task/run/message/trace source differs from the restored message. */
object GenerativeUiActionSourceGate {
    fun matches(action: GenerativeUiAction, source: GenerativeUiActionSourceIdentity): Boolean =
        source.isAssistantMessage && source.messageId.isNotBlank() &&
            !source.taskId.isNullOrBlank() && !source.runId.isNullOrBlank() &&
            !source.executionId.isNullOrBlank() &&
            action.sourceKind == GenerativeUiActionSourceKind.ASSISTANT_MESSAGE &&
            action.sourceTaskId == source.taskId &&
            action.sourceRunId == source.runId &&
            action.sourceMessageId == source.messageId &&
            action.sourceExecutionId == source.executionId
}
