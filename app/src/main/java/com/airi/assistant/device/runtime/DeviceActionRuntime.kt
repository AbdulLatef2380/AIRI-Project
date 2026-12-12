package com.airi.assistant.device.runtime

import com.airi.assistant.core.ExecutionTraceGateway
import com.airi.assistant.ui.activity.ActivityCategory
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/** Feature flags are closed by default; rollout cannot silently enable device actions. */
class DeviceActionRuntime(
    private val governance: SharedExecutionGovernance,
    private val featureEnabled: () -> Boolean = { false },
) {
    private val adapters = LinkedHashMap<String, DeviceActionAdapter>()
    private val lock = Mutex()
    private val killSwitch = AtomicBoolean(false)

    fun setKillSwitch(active: Boolean) { killSwitch.set(active) }
    fun isKillSwitchActive(): Boolean = killSwitch.get()

    suspend fun register(adapter: DeviceActionAdapter) = lock.withLock {
        check(adapters[adapter.adapterId] == null) { "Duplicate device adapter: ${adapter.adapterId}" }
        adapters[adapter.adapterId] = adapter
    }

    suspend fun adapterSnapshot(): List<DeviceActionAdapter> = lock.withLock { adapters.values.toList() }

    /** Preview/admission and execution are separate calls; no adapter is invoked before a permit. */
    suspend fun execute(
        request: DeviceActionRequest,
        agentId: String,
        adapterId: String? = null,
    ): DeviceActionResult {
        if (!featureEnabled() || killSwitch.get()) return rejected(DeviceActionResultStatus.UNSUPPORTED, "device_runtime_disabled_or_killed")
        val admission = governance.admit(request, agentId)
        if (admission !is CapabilityAdmission.Accepted) {
            val rejected = admission as CapabilityAdmission.Rejected
            return rejected(
                when (rejected.code) {
                    CapabilityAdmission.Code.HANDOFF_REQUIRED -> DeviceActionResultStatus.USER_HANDOFF_REQUIRED
                    CapabilityAdmission.Code.NOT_AVAILABLE -> DeviceActionResultStatus.OS_RESTRICTED
                    CapabilityAdmission.Code.UNKNOWN_CAPABILITY,
                    CapabilityAdmission.Code.UNSUPPORTED_OPERATION -> DeviceActionResultStatus.UNSUPPORTED
                    else -> DeviceActionResultStatus.FAILED
                },
                rejected.status.reason ?: rejected.code.name.lowercase(),
            )
        }
        val action = admission.action
        val adapter = adapterSnapshot().firstOrNull { candidate ->
            (adapterId == null || candidate.adapterId == adapterId) &&
                candidate.capabilityId == action.capabilityId && candidate.supports(action.operation)
        } ?: run {
            governance.releaseUnknown(action)
            return rejected(DeviceActionResultStatus.UNSUPPORTED, "adapter_not_registered")
        }
        val permit = governance.issuePermit(admission) ?: return rejected(DeviceActionResultStatus.FAILED, "permit_not_issued")
        if (!permit.claim(action)) {
            governance.releaseUnknown(action)
            return rejected(DeviceActionResultStatus.FAILED, "permit_rejected")
        }
        trace(action, "admitted")
        val result = runCatching { adapter.execute(action) }.getOrElse {
            DeviceActionResult(
                status = DeviceActionResultStatus.FAILED,
                success = false,
                verification = "adapter_exception",
                redactedMessage = it.message ?: "adapter failed",
            )
        }
        val verified = runCatching { adapter.verify(action, result) }.getOrElse {
            DeviceActionResult(
                status = DeviceActionResultStatus.UNKNOWN,
                success = false,
                verification = "verification_failed",
                redactedMessage = it.message ?: "verification failed",
            )
        }
        governance.markCompleted(action, verified)
        trace(action, if (verified.success) "verified" else "failed")
        return verified
    }

    private fun trace(action: PreparedDeviceAction, phase: String) {
        ExecutionTraceGateway.emitExecution(
            executionId = action.executionId,
            actionId = action.actionId,
            phase = phase,
            message = "Device action $phase",
            category = ActivityCategory.SYSTEM,
            machineTag = "device_action_runtime:$phase",
        )
    }

    private fun rejected(status: DeviceActionResultStatus, reason: String) = DeviceActionResult(
        status = status,
        success = false,
        verification = "not_executed",
        userActionRequired = status == DeviceActionResultStatus.USER_HANDOFF_REQUIRED,
        nextStep = if (status == DeviceActionResultStatus.USER_HANDOFF_REQUIRED) "complete_user_handoff" else null,
        redactedMessage = reason,
    )
}
