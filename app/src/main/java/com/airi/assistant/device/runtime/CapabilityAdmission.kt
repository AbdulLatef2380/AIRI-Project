package com.airi.assistant.device.runtime

import com.airi.assistant.security.ExecutionFirewall
import com.airi.assistant.security.ScopedPermissionRegistry

sealed class CapabilityAdmission {
    data class Accepted(val action: PreparedDeviceAction, val status: DeviceCapabilityStatus) : CapabilityAdmission()
    data class Rejected(val status: DeviceCapabilityStatus, val code: Code) : CapabilityAdmission()

    enum class Code {
        INVALID_REQUEST, UNKNOWN_CAPABILITY, UNSUPPORTED_OPERATION, NOT_AVAILABLE,
        DISABLED, UNAUTHORIZED, APPROVAL_REQUIRED, HANDOFF_REQUIRED, FIREWALL_DENIED,
        FEATURE_DISABLED, DUPLICATE_OR_UNKNOWN_OUTCOME,
    }
}

/** Request input is deliberately separate from PreparedDeviceAction. */
data class DeviceActionRequest(
    val capabilityId: String,
    val operation: String,
    val target: String,
    val arguments: Map<String, String> = emptyMap(),
    val actionId: String,
    val executionId: String,
    val idempotencyKey: String,
    val previewApproved: Boolean = false,
    val explicitlyApproved: Boolean = false,
    val requestedBackground: Boolean = false,
)

/**
 * Shared gate for native device actions. It does not execute Android APIs and it
 * never turns a boolean approval into an execution permit without rebinding all
 * hashes and ownership coordinates.
 */
class SharedExecutionGovernance(
    private val registry: DeviceCapabilityRegistry,
    private val permissionRegistry: ScopedPermissionRegistry,
    private val firewall: ExecutionFirewall,
    private val ledger: DeviceActionLedger = InMemoryDeviceActionLedger(),
    private val featureEnabled: () -> Boolean = { false },
) {
    fun admit(request: DeviceActionRequest, agentId: String): CapabilityAdmission {
        if (!featureEnabled()) return CapabilityAdmission.Rejected(
            status = status(false, false, false, false, false, DeviceSupportState.UNKNOWN, "device_runtime_disabled", "enable_device_runtime"),
            code = CapabilityAdmission.Code.FEATURE_DISABLED,
        )
        if (request.actionId.isBlank() || request.executionId.isBlank() || request.idempotencyKey.isBlank() ||
            request.capabilityId.isBlank() || request.operation.isBlank() || request.target.isBlank()
        ) return reject(CapabilityAdmission.Code.INVALID_REQUEST, "invalid_request")
        val capability = registry.get(request.capabilityId)
            ?: return reject(CapabilityAdmission.Code.UNKNOWN_CAPABILITY, "unknown_capability")
        if (!capability.supports(request.operation)) return reject(CapabilityAdmission.Code.UNSUPPORTED_OPERATION, "unsupported_operation")
        if (request.requestedBackground && !capability.supportsBackground) return reject(CapabilityAdmission.Code.HANDOFF_REQUIRED, "background_not_supported")
        val supportState = when (capability.distributionAvailability) {
            DeviceDistributionAvailability.NATIVE, DeviceDistributionAvailability.BOTH -> DeviceSupportState.SUPPORTED_DIRECT
            DeviceDistributionAvailability.USER_HANDOFF -> DeviceSupportState.USER_HANDOFF_REQUIRED
            DeviceDistributionAvailability.NONE -> DeviceSupportState.UNSUPPORTED
        }
        if (supportState == DeviceSupportState.UNSUPPORTED) return reject(CapabilityAdmission.Code.NOT_AVAILABLE, "unsupported")
        if (!ledger.reserve(request.idempotencyKey)) {
            return reject(CapabilityAdmission.Code.DUPLICATE_OR_UNKNOWN_OUTCOME, "idempotency_in_doubt")
        }
        val authorized = capability.requiredPermissions.all { permission ->
            permission.toPermissionOrNull()?.let { candidate ->
                runCatching { permissionRegistry.require(agentId, candidate) }.isSuccess
            } == true
        }
        if (!authorized) {
            ledger.release(request.idempotencyKey)
            return CapabilityAdmission.Rejected(
                DeviceCapabilityStatus(true, true, true, false, false, DeviceSupportState.SUPPORTED_WITH_PERMISSION, "required_permission_missing", "grant_permission"),
                CapabilityAdmission.Code.UNAUTHORIZED,
            )
        }
        val action = PreparedDeviceAction(
            capabilityId = capability.capabilityId,
            operation = request.operation,
            target = request.target,
            arguments = request.arguments.toSortedMap(),
            riskLevel = capability.riskLevel,
            approvalPolicy = capability.approvalPolicy,
            supportsBackground = capability.supportsBackground,
            reversible = capability.reversible,
            requiredPermissions = capability.requiredPermissions,
            distributionAvailability = capability.distributionAvailability,
            actionId = request.actionId,
            executionId = request.executionId,
            idempotencyKey = request.idempotencyKey,
            canonicalTarget = canonicalTarget(request.target),
            argumentsHash = DeviceActionHash.arguments(request.arguments),
        )
        val approved = when (capability.approvalPolicy) {
            DeviceApprovalPolicy.NONE -> true
            DeviceApprovalPolicy.USER_PREVIEW -> request.previewApproved
            DeviceApprovalPolicy.EXPLICIT_APPROVAL -> request.explicitlyApproved
        }
        if (!approved) {
            ledger.release(request.idempotencyKey)
            return CapabilityAdmission.Rejected(
                DeviceCapabilityStatus(true, true, true, true, false, DeviceSupportState.SUPPORTED_DIRECT, "preview_or_approval_required", "request_explicit_approval"),
                CapabilityAdmission.Code.APPROVAL_REQUIRED,
            )
        }
        val firewallPermissions = capability.requiredPermissions.mapNotNull { it.toPermissionOrNull() }.toSet()
        if (firewallPermissions.size != capability.requiredPermissions.size) {
            ledger.release(request.idempotencyKey)
            return reject(CapabilityAdmission.Code.FIREWALL_DENIED, "unknown_required_permission")
        }
        val firewallAllowed = runCatching { firewall.guardCapability(agentId, firewallPermissions) }.isSuccess
        if (!firewallAllowed) { ledger.release(request.idempotencyKey); return reject(CapabilityAdmission.Code.FIREWALL_DENIED, "firewall_denied") }
        return CapabilityAdmission.Accepted(action, status(true, true, true, true, true, supportState, null, null))
    }

    fun issuePermit(admission: CapabilityAdmission): ActionExecutionPermit? =
        (admission as? CapabilityAdmission.Accepted)?.let { ActionExecutionPermit.issue(it.action) }

    fun markCompleted(action: PreparedDeviceAction, result: DeviceActionResult) {
        // Both success and unknown/failure are terminal evidence. An ambiguous
        // outcome must remain non-replayable after process death.
        ledger.record(action.idempotencyKey, DeviceActionLedger.State.COMPLETED)
    }

    fun releaseUnknown(action: PreparedDeviceAction) { ledger.release(action.idempotencyKey) }

    private fun reject(code: CapabilityAdmission.Code, reason: String): CapabilityAdmission.Rejected =
        CapabilityAdmission.Rejected(status(false, false, false, false, false, DeviceSupportState.UNKNOWN, reason, reason), code)

    private fun status(registered: Boolean, available: Boolean, enabled: Boolean, authorized: Boolean, approved: Boolean, support: DeviceSupportState, reason: String?, next: String?) =
        DeviceCapabilityStatus(registered, available, enabled, authorized, approved, support, reason, next)

    private fun canonicalTarget(target: String): String = target.trim().lowercase()

    private fun String.toPermissionOrNull(): ScopedPermissionRegistry.AgentPermission? =
        runCatching { ScopedPermissionRegistry.AgentPermission.valueOf(this) }.getOrNull()
}
