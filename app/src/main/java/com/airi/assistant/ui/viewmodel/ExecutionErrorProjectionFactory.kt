package com.airi.assistant.ui.viewmodel

import com.airi.assistant.agent.loop.AgentLoop
import com.airi.assistant.execution.ExecutionFailure

/** Converts typed execution failures into the message-scoped UI projection without losing metadata. */
object ExecutionErrorProjectionFactory {
    fun timeoutFailureOrFallback(
        failure: ExecutionFailure?,
        partialOutputExists: Boolean,
    ): ExecutionFailure = failure ?: ExecutionFailure(
        type = ExecutionFailure.Type.AGENT_TIMEOUT,
        stage = ExecutionFailure.Stage.AGENT_LOOP,
        code = "timeout_without_metadata",
        partialOutputExists = partialOutputExists,
        recoveryAction = ExecutionFailure.RecoveryAction.START_NEW_REQUEST,
    )

    fun fromFailure(
        failure: ExecutionFailure,
        executionId: String,
        requestId: String,
        sessionId: String,
        replyToMessageId: Long,
        partialResponseSaved: Boolean,
        toolFailures: List<AgentLoop.ToolFailureDetails>,
        resolveMessage: (Int) -> String,
    ): ExecutionErrorProjection {
        val classification = ExecutionFailurePolicy.classify(failure)
        val messageResId = ExecutionFailurePolicy.messageResId(classification.kind)
        return ExecutionErrorProjection(
            executionId = executionId,
            requestId = requestId,
            message = resolveMessage(messageResId),
            messageResId = messageResId,
            failureCode = failure.code ?: failure.type.name,
            stage = classification.stage,
            sessionId = sessionId,
            replyToMessageId = replyToMessageId,
            partialResponseSaved = partialResponseSaved,
            failureType = failure.type,
            recoveryAction = failure.recoveryAction,
            retryable = failure.retryable,
            retryAfterMs = failure.retryAfterMs,
            toolFailures = toolFailures,
        )
    }
}
