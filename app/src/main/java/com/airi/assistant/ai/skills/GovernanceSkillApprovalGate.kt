package com.airi.assistant.ai.skills

import com.airi.assistant.agent.durable.ApprovalGrantScope
import com.airi.assistant.security.PermissionGovernanceLayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/** Immutable, user-facing request bound to the exact invocation being paused. */
data class SkillApprovalRequest(
    val skillId: String,
    val toolName: String,
    val description: String,
    val riskLevel: PermissionGovernanceLayer.RiskLevel,
    val sessionId: String? = null,
    val taskId: String? = null,
    val runId: String? = null,
    val stepId: String? = null,
    /** Persisted approval identity used to reattach after process recreation. */
    val approvalId: String? = null,
)

/** User decision gate. A model tool-call is never a decision. */
interface SkillApprovalGate {
    suspend fun awaitApproval(request: SkillApprovalRequest): Boolean
    fun approveFromTrustedUi(approvalId: String): Boolean
    fun denyFromTrustedUi(approvalId: String): Boolean
}

/**
 * Bridges PermissionGovernanceLayer's observable pending list to the suspended
 * tool invocation. Approvals are one-shot and bound to this exact action.
 */
class GovernanceSkillApprovalGate(
    private val governance: PermissionGovernanceLayer,
    private val timeoutMs: Long = 60_000L,
) : SkillApprovalGate {
    private data class Waiting(
        val action: String,
        val completion: CompletableDeferred<Boolean>,
    )

    private val waiting = ConcurrentHashMap<String, Waiting>()

    override suspend fun awaitApproval(request: SkillApprovalRequest): Boolean {
        val action = "skill:${request.skillId}:${request.toolName}"
        val approvalId = if (request.approvalId != null) {
            if (!governance.matchesApproval(
                    approvalId = request.approvalId,
                    action = action,
                    taskId = request.taskId,
                    runId = request.runId,
                    stepId = request.stepId,
                )) return false
            request.approvalId
        } else governance.requestApproval(
                action = action,
                description = request.description,
                riskLevel = request.riskLevel,
                sourceSessionId = request.sessionId,
                taskId = request.taskId,
                runId = request.runId,
                stepId = request.stepId,
                expiresInMs = timeoutMs,
            )
        val waiter = Waiting(action, CompletableDeferred())
        waiting[approvalId] = waiter
        return try {
            withTimeoutOrNull(timeoutMs) {
                if (!request.taskId.isNullOrBlank()) {
                    // Durable task state is authoritative and survives UI/process recreation.
                    // The in-memory deferred is only a wake-up optimization.
                    while (true) {
                        when (governance.durableApprovalStatus(approvalId)) {
                            com.airi.assistant.agent.durable.TaskApprovalStatus.APPROVED -> return@withTimeoutOrNull true
                            com.airi.assistant.agent.durable.TaskApprovalStatus.DENIED,
                            com.airi.assistant.agent.durable.TaskApprovalStatus.DECLINED,
                            com.airi.assistant.agent.durable.TaskApprovalStatus.EXPIRED,
                            com.airi.assistant.agent.durable.TaskApprovalStatus.REVOKED -> return@withTimeoutOrNull false
                            else -> {
                                if (waiter.completion.isCompleted) return@withTimeoutOrNull waiter.completion.await()
                                delay(100)
                            }
                        }
                    }
                } else {
                    // No durable context: retain the existing live-only path and fail closed on timeout.
                    waiter.completion.await()
                }
            } == true
        } finally {
            waiting.remove(approvalId, waiter)
            if (governance.pendingApprovals.value.any { it.id == approvalId }) {
                governance.denyAction(approvalId, "Approval expired or invocation cancelled")
            }
        }
    }

    override fun approveFromTrustedUi(approvalId: String): Boolean = resolve(approvalId, true)
    override fun denyFromTrustedUi(approvalId: String): Boolean = resolve(approvalId, false)

    private fun resolve(approvalId: String, approved: Boolean): Boolean {
        val waiter = waiting[approvalId] ?: return false
        val pending = governance.pendingApprovals.value.firstOrNull { it.id == approvalId } ?: return false
        if (pending.action != waiter.action || !pending.action.startsWith("skill:")) return false

        val recorded = if (approved) {
            governance.approveAction(approvalId, ApprovalGrantScope.ONCE)
        } else {
            governance.denyAction(approvalId, "Denied by user")
        }
        if (!recorded) return false
        return waiter.completion.complete(approved)
    }
}
