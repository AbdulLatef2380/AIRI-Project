package com.airi.assistant.device.runtime

import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Fully bound action; raw tool names and untyped argument bags are not accepted downstream. */
data class PreparedDeviceAction internal constructor(
    val capabilityId: String,
    val operation: String,
    val target: String,
    val arguments: Map<String, String>,
    val riskLevel: DeviceRiskLevel,
    val approvalPolicy: DeviceApprovalPolicy,
    val supportsBackground: Boolean,
    val reversible: Boolean,
    val requiredPermissions: Set<String>,
    val distributionAvailability: DeviceDistributionAvailability,
    val actionId: String,
    val executionId: String,
    val idempotencyKey: String,
    val canonicalTarget: String,
    val argumentsHash: String,
) {
    init {
        require(capabilityId.isNotBlank() && operation.isNotBlank() && target.isNotBlank())
        require(actionId.isNotBlank() && executionId.isNotBlank() && idempotencyKey.isNotBlank())
        require(argumentsHash == DeviceActionHash.arguments(arguments))
        require(canonicalTarget.isNotBlank())
    }
}

/** Opaque, single-use authorization. Only SharedExecutionGovernance can issue one. */
class ActionExecutionPermit private constructor(
    internal val actionId: String,
    internal val executionId: String,
    internal val idempotencyKey: String,
    internal val canonicalTarget: String,
    internal val argumentsHash: String,
    private val nonce: String,
) {
    private val claimed = AtomicBoolean(false)

    internal fun claim(action: PreparedDeviceAction): Boolean =
        !claimed.get() &&
            action.actionId == actionId &&
            action.executionId == executionId &&
            action.idempotencyKey == idempotencyKey &&
            action.canonicalTarget == canonicalTarget &&
            action.argumentsHash == argumentsHash &&
            claimed.compareAndSet(false, true)

    internal companion object {
        fun issue(action: PreparedDeviceAction): ActionExecutionPermit = ActionExecutionPermit(
            actionId = action.actionId,
            executionId = action.executionId,
            idempotencyKey = action.idempotencyKey,
            canonicalTarget = action.canonicalTarget,
            argumentsHash = action.argumentsHash,
            nonce = UUID.randomUUID().toString(),
        )
    }
}

enum class DeviceActionResultStatus { SUCCESS, USER_HANDOFF_REQUIRED, OS_RESTRICTED, UNSUPPORTED, UNKNOWN, FAILED }

data class DeviceActionResult(
    val status: DeviceActionResultStatus,
    val success: Boolean,
    val verification: String,
    val evidence: Map<String, String> = emptyMap(),
    val userActionRequired: Boolean = false,
    val nextStep: String? = null,
    val redactedMessage: String = "",
)

/** Adapter boundary for native Android implementations and explicit user handoffs. */
interface DeviceActionAdapter {
    val adapterId: String
    val capabilityId: String
    fun supports(operation: String): Boolean
    suspend fun execute(action: PreparedDeviceAction): DeviceActionResult
    suspend fun verify(action: PreparedDeviceAction, result: DeviceActionResult): DeviceActionResult = result
}
