package com.airi.assistant.ui.computer

import com.airi.assistant.agent.durable.ApprovalGrantScope
import com.airi.assistant.core.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Resolves an approval the same way from the tasks screen and the AIRI Computer. */
internal object ApprovalActions {
    // Outlives the screen: closing a sheet must not cancel the resumed work.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun approve(approvalId: String, grant: ApprovalGrantScope) {
        val governance = ServiceLocator.permissionGovernanceLayer
        val live = governance.pendingApprovals.value.firstOrNull { it.id == approvalId }
        if (live?.action?.startsWith("skill:") == true) {
            // Skill tool approvals are always single-use.
            ServiceLocator.skillApprovalGate.approveFromTrustedUi(approvalId)
            return
        }
        if (!governance.approveAction(approvalId, grant)) {
            ServiceLocator.calendarCreateRuntime.reconcileExpiredApprovals()
            ServiceLocator.calendarCreateRuntime.reconcileApproval(approvalId)
            return
        }
        if (live?.action == "terminal_expanded_session") {
            ServiceLocator.terminalExecutionGateway.grantExpandedSession(
                sourceSessionId = live.sourceSessionId.orEmpty(),
                taskId = live.taskId.orEmpty(),
                runId = live.runId.orEmpty(),
            )
        }
        scope.launch {
            if (ServiceLocator.approvalContinuationRuntime.resume(approvalId) == null &&
                ServiceLocator.projectFileEditRuntime.resume(approvalId) == null
            ) {
                ServiceLocator.calendarCreateRuntime.resume(approvalId)
            }
        }
    }

    fun deny(approvalId: String) {
        val governance = ServiceLocator.permissionGovernanceLayer
        val live = governance.pendingApprovals.value.firstOrNull { it.id == approvalId }
        if (live?.action?.startsWith("skill:") == true) {
            ServiceLocator.skillApprovalGate.denyFromTrustedUi(approvalId)
            return
        }
        if (!governance.denyAction(approvalId)) return
        ServiceLocator.projectFileEditRuntime.reconcileApproval(approvalId)
        ServiceLocator.calendarCreateRuntime.reconcileApproval(approvalId)
    }
}
