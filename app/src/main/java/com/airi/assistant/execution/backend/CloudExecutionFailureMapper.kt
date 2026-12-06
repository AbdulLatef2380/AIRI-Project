package com.airi.assistant.execution.backend

import com.airi.assistant.execution.ExecutionFailure
import com.airi.assistant.execution.cloud.CloudErrorType

/** Pure, prose-independent normalization of provider transport errors. */
internal object CloudExecutionFailureMapper {
    fun map(
        errorType: CloudErrorType,
        providerId: String,
        modelId: String?,
        retryable: Boolean,
        retryAfterMs: Long?,
        partialOutputExists: Boolean,
        safeMessage: String,
    ): ExecutionFailure {
        val failureType = when (errorType) {
            CloudErrorType.RATE_LIMITED -> ExecutionFailure.Type.PROVIDER_RATE_LIMIT
            CloudErrorType.QUOTA_EXCEEDED -> ExecutionFailure.Type.PROVIDER_QUOTA_EXHAUSTED
            CloudErrorType.CREDIT_EXHAUSTED -> ExecutionFailure.Type.PROVIDER_CREDIT_EXHAUSTED
            CloudErrorType.SPEND_LIMIT -> ExecutionFailure.Type.PROVIDER_SPEND_LIMIT
            CloudErrorType.UNAUTHORIZED -> ExecutionFailure.Type.PROVIDER_CREDENTIALS
            CloudErrorType.MODEL_NOT_FOUND -> ExecutionFailure.Type.PROVIDER_MODEL_UNAVAILABLE
            CloudErrorType.SERVER_ERROR, CloudErrorType.TEMPORARY_OVERLOAD ->
                ExecutionFailure.Type.PROVIDER_UNAVAILABLE
            CloudErrorType.PROVIDER_OVERLOADED -> ExecutionFailure.Type.PROVIDER_OVERLOADED
            CloudErrorType.TIMEOUT -> ExecutionFailure.Type.PROVIDER_TIMEOUT
            CloudErrorType.CONNECTION_LOST, CloudErrorType.NETWORK_INTERRUPTION ->
                ExecutionFailure.Type.NETWORK_INTERRUPTED
            CloudErrorType.CONTENT_FILTERED -> ExecutionFailure.Type.PROVIDER_CONTENT_FILTERED
            CloudErrorType.CONTEXT_LENGTH -> ExecutionFailure.Type.PROVIDER_CONTEXT_LIMIT
            CloudErrorType.INVALID_REQUEST, CloudErrorType.TOOL_SCHEMA_INVALID ->
                ExecutionFailure.Type.PROVIDER_REJECTED
            CloudErrorType.CANCELLED -> ExecutionFailure.Type.CANCELLED
            CloudErrorType.AGENT_TIMEOUT -> ExecutionFailure.Type.AGENT_TIMEOUT
            CloudErrorType.INTERNAL_ERROR -> ExecutionFailure.Type.INTERNAL_ERROR
            CloudErrorType.UNKNOWN -> ExecutionFailure.Type.UNKNOWN
        }
        val recoveryAction = when (failureType) {
            ExecutionFailure.Type.PROVIDER_CREDENTIALS -> ExecutionFailure.RecoveryAction.FIX_CREDENTIALS
            ExecutionFailure.Type.PROVIDER_MODEL_UNAVAILABLE -> ExecutionFailure.RecoveryAction.SELECT_MODEL
            ExecutionFailure.Type.PROVIDER_CONTEXT_LIMIT -> ExecutionFailure.RecoveryAction.REDUCE_CONTEXT
            ExecutionFailure.Type.PROVIDER_RATE_LIMIT,
            ExecutionFailure.Type.PROVIDER_TIMEOUT,
            ExecutionFailure.Type.NETWORK_INTERRUPTED,
            ExecutionFailure.Type.PROVIDER_UNAVAILABLE,
            ExecutionFailure.Type.PROVIDER_OVERLOADED -> ExecutionFailure.RecoveryAction.RETRY_AFTER_DELAY
            ExecutionFailure.Type.CANCELLED -> ExecutionFailure.RecoveryAction.NONE
            else -> ExecutionFailure.RecoveryAction.CHANGE_PROVIDER
        }
        return ExecutionFailure(
            type = failureType,
            stage = ExecutionFailure.Stage.PROVIDER,
            code = "cloud_${errorType.name.lowercase()}",
            providerId = providerId,
            modelId = modelId,
            retryable = retryable,
            retryAfterMs = retryAfterMs,
            partialOutputExists = partialOutputExists,
            recoveryAction = recoveryAction,
            safeMessage = safeMessage,
        )
    }
}
