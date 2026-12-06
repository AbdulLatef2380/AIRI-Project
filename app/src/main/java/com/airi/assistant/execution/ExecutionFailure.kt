package com.airi.assistant.execution

/** Machine-readable terminal failure passed from execution backends to the request projection. */
data class ExecutionFailure(
    val type: Type,
    val stage: Stage,
    val code: String? = null,
    val providerId: String? = null,
    val modelId: String? = null,
    val retryable: Boolean = false,
    val retryAfterMs: Long? = null,
    val partialOutputExists: Boolean = false,
    val sideEffectState: SideEffectState = SideEffectState.NOT_APPLICABLE,
    val recoveryAction: RecoveryAction = RecoveryAction.NONE,
    /** Safe, bounded diagnostic only; raw provider response bodies must never be stored here. */
    val safeMessage: String? = null,
    val toolName: String? = null,
    val toolCode: String? = null,
    val toolProvenance: String? = null,
) {
    enum class Type {
        UNKNOWN,
        NETWORK_UNAVAILABLE,
        NETWORK_INTERRUPTED,
        PROVIDER_CREDENTIALS,
        PROVIDER_MODEL_UNAVAILABLE,
        PROVIDER_QUOTA_EXHAUSTED,
        PROVIDER_CREDIT_EXHAUSTED,
        PROVIDER_SPEND_LIMIT,
        PROVIDER_REJECTED,
        PROVIDER_CONTEXT_LIMIT,
        PROVIDER_CONTENT_FILTERED,
        PROVIDER_RATE_LIMIT,
        PROVIDER_TIMEOUT,
        PROVIDER_UNAVAILABLE,
        PROVIDER_OVERLOADED,
        LOCAL_MODEL_ERROR,
        LOCAL_MODEL_CANCELLED,
        TOOL_FAILED,
        ARTIFACT_FAILED,
        PROCESS_INTERRUPTED,
        AGENT_TIMEOUT,
        /** An AIRI runtime failure not attributable to the provider or user input. */
        INTERNAL_ERROR,
        RESPONSE_FAILED,
        EMPTY_RESPONSE,
        CANCELLED,
    }

    enum class Stage { PREPARATION, PROVIDER, LOCAL_INFERENCE, AGENT_LOOP, TOOL, RESPONSE, ATTACHMENT, PERSISTENCE }
    enum class SideEffectState { NOT_APPLICABLE, NOT_STARTED, CONFIRMED, UNKNOWN }
    enum class RecoveryAction {
        NONE,
        RETRY_AFTER_DELAY,
        CHANGE_PROVIDER,
        FIX_CREDENTIALS,
        SELECT_MODEL,
        REDUCE_CONTEXT,
        REVIEW_REQUEST,
        VERIFY_BEFORE_RETRY,
        START_NEW_REQUEST,
        REOPEN_APP,
    }

    companion object {
        /** Compatibility mapping for legacy backend callbacks; intentionally does not parse prose. */
        fun legacy(
            origin: ExecOrigin,
            partialOutputExists: Boolean = false,
        ): ExecutionFailure = when (origin) {
            ExecOrigin.LOCAL -> ExecutionFailure(
                type = Type.LOCAL_MODEL_ERROR,
                stage = Stage.LOCAL_INFERENCE,
                code = "legacy_local_backend_error",
                partialOutputExists = partialOutputExists,
                recoveryAction = RecoveryAction.REOPEN_APP,
            )
            ExecOrigin.CLOUD -> ExecutionFailure(
                type = Type.UNKNOWN,
                stage = Stage.PROVIDER,
                code = "legacy_cloud_backend_error",
                partialOutputExists = partialOutputExists,
                recoveryAction = RecoveryAction.CHANGE_PROVIDER,
            )
            ExecOrigin.HYBRID -> ExecutionFailure(
                type = Type.UNKNOWN,
                stage = Stage.RESPONSE,
                code = "legacy_backend_error",
                partialOutputExists = partialOutputExists,
                recoveryAction = RecoveryAction.START_NEW_REQUEST,
            )
            ExecOrigin.NONE -> ExecutionFailure(
                type = Type.UNKNOWN,
                stage = Stage.AGENT_LOOP,
                code = "legacy_execution_error",
                partialOutputExists = partialOutputExists,
                recoveryAction = RecoveryAction.START_NEW_REQUEST,
            )
        }
    }
}
