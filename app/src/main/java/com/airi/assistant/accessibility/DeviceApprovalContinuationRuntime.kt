package com.airi.assistant.accessibility

import com.airi.assistant.agent.durable.DurableTaskManager

/**
 * Reconciles approved device actions after process death.
 *
 * A device action is intentionally persisted as hashes and stable identities,
 * not as raw node text, screenshots, or Android objects. Consequently a fresh
 * process must not guess a payload from the model or UI. Until a trusted
 * accessibility bridge supplies the exact hash-matching payload, recovery is
 * fail-closed and records an unsuccessful continuation rather than replaying an
 * ambiguous side effect.
 */
class DeviceApprovalContinuationRuntime(
    private val durableTaskManager: DurableTaskManager,
) {
    data class Reconciliation(
        val approvalId: String,
        val continuationId: String,
        val reconciled: Boolean,
        val reason: String,
    )

    /**
     * No device action is invoked here. This is deliberately a reconciliation
     * seam for a future bridge that can prove the exact target and arguments.
     */
    fun reconcileApprovedAfterRecovery(): List<Reconciliation> =
        durableTaskManager.approvedDeviceActionApprovalIds().mapNotNull { approvalId ->
            val continuation = durableTaskManager.continuationForApproval(approvalId)
                ?: return@mapNotNull null
            Reconciliation(
                approvalId = approvalId,
                continuationId = continuation.id,
                reconciled = false,
                reason = "device_payload_not_reconstructible_without_trusted_bridge",
            )
        }
}
