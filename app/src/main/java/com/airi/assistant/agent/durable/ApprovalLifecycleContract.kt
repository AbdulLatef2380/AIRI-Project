package com.airi.assistant.agent.durable

/**
 * Result of preparing or resolving one exact approval request.
 *
 * [Denied] is reserved for an explicit user decision. Infrastructure and
 * lifecycle failures must never be projected as a user rejection, otherwise
 * the UI can claim that the user denied a prompt that was never shown.
 */
sealed interface ApprovalResult {
    data class Approved(val continuationId: String) : ApprovalResult
    data class Denied(val reason: String) : ApprovalResult
    data class Pending(val approvalId: String) : ApprovalResult
    data class Unavailable(val reason: String, val recoverable: Boolean) : ApprovalResult
    data class Expired(val approvalId: String) : ApprovalResult
    data class Failed(val errorCode: String) : ApprovalResult
}

/** One vocabulary for authorization, approval, execution, and recovery UI. */
enum class ApprovalLifecycleState {
    ALLOW,
    NOT_REQUIRED,
    PENDING_APPROVAL,
    APPROVED,
    RESUMING,
    DENIED,
    ALTERNATIVE_PLANNING,
    EXPIRED,
    CANCELLED,
    PERMISSION_DENIED,
    AUTH_REQUIRED,
    NOT_READY,
    COMPLETED,
    FAILED,
}

/** User decision submitted to the durable authority; UI components are projections only. */
data class ApprovalDecisionRequest(
    val approvalId: String,
    val decision: Decision,
    val note: String = "",
    val alternative: String? = null,
    /** Exact durable coordinates supplied by the rendered approval surface. */
    val taskId: String? = null,
    val taskRunId: String? = null,
    val stepId: String? = null,
    val actionId: String? = null,
    val expectedStateVersion: Long? = null,
) {
    enum class Decision { APPROVE, DENY, ALTERNATIVE }

    fun boundedNote(): String = note.replace(Regex("\\s+"), " ").trim().take(480)

    fun boundedAlternative(): String? = alternative
        ?.replace(Regex("\\s+"), " ")
        ?.trim()
        ?.take(480)
        ?.takeIf { it.isNotEmpty() }
}

/**
 * Read-only projection generated from durable records. It contains no callbacks
 * or authority-bearing Boolean; approve/deny operations must return through the
 * manager using [ApprovalDecisionRequest].
 */
data class ApprovalUiProjection(
    val approvalId: String,
    val taskId: String,
    val missionId: String,
    val projectId: String?,
    val runId: String?,
    val taskRunId: String?,
    val stepId: String?,
    val actionId: String,
    val stateVersion: Long,
    val action: String,
    val description: String,
    val riskLevel: String,
    val expiresAtMs: Long,
    val approvalStatus: TaskApprovalStatus,
    val continuationStatus: ApprovalContinuationStatus?,
    val state: ApprovalLifecycleState,
    val decisionReason: String,
    /** Explicit display fields; UI must not reconstruct them from action text. */
    val expectedImpact: String = "",
    val scopeSummary: String = "",
    val authorizationState: ApprovalLifecycleState = ApprovalLifecycleState.NOT_READY,
    val afterDecision: String = "",
) {
    companion object {
        fun from(task: DurableTask, approval: TaskApproval, nowMs: Long): ApprovalUiProjection {
            val continuation = task.approvalContinuations.firstOrNull { it.approvalId == approval.id }
            val expired = approval.expiresAtMs <= nowMs || continuation?.isExpired(nowMs) == true
            val state = when {
                expired && approval.status == TaskApprovalStatus.PENDING -> ApprovalLifecycleState.EXPIRED
                approval.status == TaskApprovalStatus.PENDING -> ApprovalLifecycleState.PENDING_APPROVAL
                approval.status == TaskApprovalStatus.EXPIRED -> ApprovalLifecycleState.EXPIRED
                approval.status == TaskApprovalStatus.DENIED || approval.status == TaskApprovalStatus.DECLINED ->
                    if (approval.decisionReason.startsWith("Alternative planning requested")) ApprovalLifecycleState.ALTERNATIVE_PLANNING
                    else ApprovalLifecycleState.DENIED
                approval.status == TaskApprovalStatus.REVOKED -> ApprovalLifecycleState.CANCELLED
                continuation?.status == ApprovalContinuationStatus.CLAIMED -> ApprovalLifecycleState.RESUMING
                continuation?.status == ApprovalContinuationStatus.COMPLETED -> ApprovalLifecycleState.COMPLETED
                continuation?.status == ApprovalContinuationStatus.FAILED -> ApprovalLifecycleState.FAILED
                approval.status == TaskApprovalStatus.APPROVED -> ApprovalLifecycleState.APPROVED
                else -> ApprovalLifecycleState.NOT_READY
            }
            return ApprovalUiProjection(
                approvalId = approval.id,
                taskId = task.id,
                missionId = approval.missionId.ifBlank { task.missionId.orEmpty() },
                projectId = approval.projectId ?: task.projectId,
                runId = approval.runId,
                taskRunId = approval.taskRunId,
                stepId = approval.stepId,
                actionId = approval.actionId,
                stateVersion = approval.stateVersion,
                action = approval.action,
                description = approval.description,
                riskLevel = approval.riskLevel,
                expiresAtMs = approval.expiresAtMs,
                approvalStatus = approval.status,
                continuationStatus = continuation?.status,
                state = state,
                decisionReason = approval.decisionReason,
                expectedImpact = approval.description,
                scopeSummary = approval.action,
                authorizationState = when {
                    approval.status == TaskApprovalStatus.PENDING -> ApprovalLifecycleState.PENDING_APPROVAL
                    approval.status == TaskApprovalStatus.APPROVED -> ApprovalLifecycleState.APPROVED
                    else -> state
                },
                afterDecision = when (state) {
                    ApprovalLifecycleState.APPROVED -> "The task can resume after its continuation is claimed."
                    ApprovalLifecycleState.ALTERNATIVE_PLANNING -> "The rejected step must be replanned; no prior step is replayed."
                    ApprovalLifecycleState.DENIED -> "The blocked step will not execute."
                    else -> ""
                },
            )
        }
    }
}
