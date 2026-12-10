package com.airi.assistant.agent.loop.tool

/**
 * Canonical result vocabulary for capability execution.
 *
 * Providers, skills, connectors and built-in tools may keep their internal
 * error types, but the AgentLoop consumes this bounded contract instead of
 * inferring state from provider prose.
 */
sealed interface CapabilityExecutionResult {
    data class Success(
        val executionId: String,
        val actionId: String,
        val output: ExecutionOutput,
    ) : CapabilityExecutionResult

    data class ApprovalRequired(
        val approvalId: String,
        val actionId: String,
    ) : CapabilityExecutionResult

    data class NotReady(
        val capability: String,
        val reason: String,
        val recoveryAction: String?,
    ) : CapabilityExecutionResult

    data class Unauthorized(
        val capability: String,
        val missingPermission: String,
    ) : CapabilityExecutionResult

    data class Unsupported(
        val capability: String,
        val reason: String,
    ) : CapabilityExecutionResult

    data class Failed(
        val errorCode: String,
        val retryable: Boolean,
    ) : CapabilityExecutionResult
}

/** Bounded output evidence; raw provider bodies and private paths are excluded. */
data class ExecutionOutput(
    val text: String,
    val artifactId: String? = null,
    val verified: Boolean = false,
    val provenance: ToolProvenance = ToolProvenance.SYSTEM,
    val evidenceKind: String = "generic",
)

/**
 * Converts the existing dispatcher result without changing its internal
 * protocol. This is the only translation boundary used by AgentLoop-facing
 * consumers.
 */
fun ToolDispatcher.ToolResult.toCapabilityExecutionResult(
    executionId: String,
    actionId: String,
    capability: String,
): CapabilityExecutionResult = when (this) {
    is ToolDispatcher.ToolResult.Success -> CapabilityExecutionResult.Success(
        executionId = executionId,
        actionId = actionId,
        output = ExecutionOutput(
            text = output,
            artifactId = evidence.artifactId,
            verified = evidence.semanticVerified,
            provenance = provenance,
            evidenceKind = evidence.kind.name.lowercase(),
        ),
    )
    is ToolDispatcher.ToolResult.Error -> when {
        confirmationRequest != null || approval != null || code == ToolErrorCodes.APPROVAL_REQUIRED ->
            CapabilityExecutionResult.ApprovalRequired(
                approvalId = approval?.approvalId ?: actionId,
                actionId = actionId,
            )
        code == ToolErrorCodes.AUTH_REQUIRED ||
            code == ToolErrorCodes.PERMISSION_DENIED ||
            code == ToolErrorCodes.IMAGE_PROVIDER_AUTH ||
            code == ToolErrorCodes.GENERATION_PROVIDER_AUTH ->
            CapabilityExecutionResult.Unauthorized(capability, code)
        code == ToolErrorCodes.UNSUPPORTED ||
            code == ToolErrorCodes.MEDIA_GENERATION_UNSUPPORTED ->
            CapabilityExecutionResult.Unsupported(capability, code)
        code == ToolErrorCodes.NOT_CONNECTED ||
            code == ToolErrorCodes.NETWORK_UNAVAILABLE ||
            code == ToolErrorCodes.MEMORY_UNAVAILABLE ||
            code == ToolErrorCodes.MEDIA_GENERATION_CLOUD_DISABLED ||
            code == ToolErrorCodes.MEDIA_GENERATION_KEY_MISSING ->
            CapabilityExecutionResult.NotReady(capability, code, recoveryActionFor(code))
        else -> CapabilityExecutionResult.Failed(code, retryable)
    }
}

private fun recoveryActionFor(code: String): String? = when (code) {
    ToolErrorCodes.AUTH_REQUIRED,
    ToolErrorCodes.IMAGE_PROVIDER_AUTH,
    ToolErrorCodes.GENERATION_PROVIDER_AUTH -> "authorize_provider"
    ToolErrorCodes.NOT_CONNECTED -> "connect_capability"
    ToolErrorCodes.NETWORK_UNAVAILABLE -> "check_network_and_retry"
    ToolErrorCodes.MEDIA_GENERATION_CLOUD_DISABLED -> "enable_cloud_generation"
    ToolErrorCodes.MEDIA_GENERATION_KEY_MISSING -> "configure_provider_key"
    else -> null
}
