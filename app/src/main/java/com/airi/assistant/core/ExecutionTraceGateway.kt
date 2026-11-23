package com.airi.assistant.core

import com.airi.assistant.ui.activity.ActivityCategory
import com.airi.assistant.ui.activity.ActivityEvent
import com.airi.assistant.ui.activity.ActivityMetadata
import com.airi.assistant.ui.activity.ActivityPhase
import com.airi.assistant.ui.activity.ActivityStatus
import com.airi.assistant.ui.activity.GovernanceActivityMetadata
import com.airi.assistant.ui.activity.ActivitySeverity
import com.airi.assistant.ui.activity.AgentActivityBus
import java.util.LinkedHashSet

/**
 * The single activity emission boundary for execution-owned runtime paths.
 *
 * ExecutionStatusBus remains the canonical structured lifecycle store. This
 * gateway is the compatibility/UI projection boundary: runtime components may
 * emit an execution activity here, but must not call AgentActivityBus directly.
 * The key is deliberately phase-aware so start/output/terminal evidence can
 * coexist while an accidental duplicate from another adapter is suppressed.
 */
object ExecutionTraceGateway {
    private const val MAX_DEDUPE_KEYS = 4_096
    private val lock = Any()
    private val emittedKeys = LinkedHashSet<String>()

    /** Records a policy/approval transition as bounded typed evidence, never as action content. */
    fun emitGovernance(audit: ExecutionGovernanceAudit): Boolean {
        val safe = audit.redacted()
        val kind = when (safe.type) {
            GovernanceAuditType.POLICY_DECISION -> ExecutionTraceKind.POLICY_DECISION
            GovernanceAuditType.APPROVAL_REQUESTED -> ExecutionTraceKind.APPROVAL_REQUESTED
            GovernanceAuditType.APPROVAL_WAITING -> ExecutionTraceKind.APPROVAL_WAITING
            GovernanceAuditType.APPROVAL_APPROVED -> ExecutionTraceKind.APPROVAL_APPROVED
            GovernanceAuditType.APPROVAL_REJECTED -> ExecutionTraceKind.APPROVAL_REJECTED
            GovernanceAuditType.APPROVAL_EXPIRED -> ExecutionTraceKind.APPROVAL_EXPIRED
            GovernanceAuditType.APPROVAL_EXECUTED -> ExecutionTraceKind.APPROVAL_EXECUTED
            GovernanceAuditType.APPROVAL_DECISION_UNAVAILABLE -> ExecutionTraceKind.APPROVAL_DECISION_UNAVAILABLE
        }
        val status = when (kind) {
            ExecutionTraceKind.POLICY_DECISION -> if (safe.decision == "ALLOW") ActivityStatus.COMPLETED else ActivityStatus.FAILED
            ExecutionTraceKind.APPROVAL_REQUESTED -> ActivityStatus.PENDING
            ExecutionTraceKind.APPROVAL_WAITING -> ActivityStatus.WAITING
            ExecutionTraceKind.APPROVAL_APPROVED -> ActivityStatus.COMPLETED
            ExecutionTraceKind.APPROVAL_EXECUTED -> if (safe.decision == "EXECUTED") ActivityStatus.COMPLETED else ActivityStatus.FAILED
            ExecutionTraceKind.APPROVAL_REJECTED -> ActivityStatus.CANCELLED
            ExecutionTraceKind.APPROVAL_EXPIRED -> ActivityStatus.FAILED
            ExecutionTraceKind.APPROVAL_DECISION_UNAVAILABLE -> ActivityStatus.FAILED
            else -> ActivityStatus.RUNNING
        }
        // The independent audit stream is authoritative evidence, not a fallback
        // for the execution-scoped trace. Both stores receive every transition.
        ExecutionAuditLog.enqueueGovernance(safe)
        ExecutionStatusBus.recordGovernanceAudit(safe, kind)
        return emitActivity(
            ActivityEvent(
                timestampMs = safe.timestampMs,
                message = "${safe.type.name.lowercase().replace('_', ' ')}: ${safe.decision.lowercase()}",
                executionId = safe.executionId,
                category = ActivityCategory.SYSTEM,
            severity = if (safe.decision in setOf("DENY", "REJECTED", "EXPIRED", "UNAVAILABLE")) ActivitySeverity.WARN else ActivitySeverity.INFO,
                machineTag = "governance:${safe.type.name.lowercase()}",
                metadata = ActivityMetadata(
                    phase = ActivityPhase.GOVERNANCE,
                    status = status,
                    actionId = safe.actionId,
                    governance = GovernanceActivityMetadata(
                        eventType = safe.type.name,
                        decision = safe.decision,
                        policyVersion = safe.policyVersion,
                        actorId = safe.actorId,
                        reasonCode = safe.reasonCode,
                        approvalId = safe.approvalId,
                        scope = safe.scope,
                        expiresAtMs = safe.expiresAtMs,
                        taskId = safe.taskId,
                        runId = safe.runId,
                        stepId = safe.stepId,
                    ),
                ),
            ),
            dedupeKey = "${safe.actionId}\u0000${safe.type.name}\u0000${safe.timestampMs}",
        )
    }

    /**
     * Compatibility surface for legacy producers. Keeping the old call shape
     * here lets runtime owners migrate to the single boundary without
     * duplicating ActivityEvent construction or changing user-visible text.
     */
    fun emit(
        message: String,
        category: ActivityCategory,
        severity: ActivitySeverity = ActivitySeverity.INFO,
        detail: String? = null,
        executionId: String? = null,
        machineTag: String? = null,
        actionId: String? = null,
        parentId: String? = null,
        emit: (ActivityEvent) -> Unit = AgentActivityBus::emit,
    ): Boolean = emitExecution(
        executionId = executionId,
        actionId = actionId,
        phase = machineTag ?: "legacy_event",
        message = message,
        category = category,
        severity = severity,
        detail = detail,
        machineTag = machineTag,
        parentId = parentId,
        emit = emit,
    )

    /** Routes an already-shaped legacy event through the same boundary. */
    fun emit(event: ActivityEvent): Boolean = emitActivity(event)

    fun emitExecution(
        executionId: String?,
        actionId: String? = null,
        phase: String,
        message: String,
        category: ActivityCategory,
        severity: ActivitySeverity = ActivitySeverity.INFO,
        detail: String? = null,
        machineTag: String? = null,
        parentId: String? = null,
        emit: (ActivityEvent) -> Unit = AgentActivityBus::emit,
    ): Boolean {
        val normalizedExecution = executionId?.trim().orEmpty()
        val normalizedAction = actionId?.trim().orEmpty()
        val normalizedPhase = phase.trim().lowercase().ifBlank { "event" }
        val key = if (normalizedExecution.isNotBlank() && normalizedAction.isNotBlank()) {
            "$normalizedExecution\u0000$normalizedAction\u0000$normalizedPhase"
        } else {
            null
        }
        return emitActivity(
            event = ActivityEvent(
                message = message,
                detail = detail,
                executionId = normalizedExecution.takeIf { it.isNotBlank() },
                category = category,
                severity = severity,
                machineTag = machineTag ?: "trace_gateway:$normalizedPhase",
                metadata = ActivityMetadata(
                    phase = ActivityPhase.ACTION,
                    actionId = normalizedAction.takeIf { it.isNotBlank() },
                    parentId = parentId?.takeIf { it.isNotBlank() },
                ),
            ),
            dedupeKey = key,
            emit = emit,
        )
    }

    /** Routes an already-shaped event through the same single emission boundary. */
    fun emitActivity(
        event: ActivityEvent,
        dedupeKey: String? = null,
        emit: (ActivityEvent) -> Unit = AgentActivityBus::emit,
    ): Boolean {
        if (dedupeKey != null && !claim(dedupeKey)) return false
        emit(event)
        return true
    }

    private fun claim(key: String): Boolean = synchronized(lock) {
        if (!emittedKeys.add(key)) return false
        while (emittedKeys.size > MAX_DEDUPE_KEYS) {
            emittedKeys.iterator().apply { next(); remove() }
        }
        true
    }

    internal fun resetForTests() = synchronized(lock) { emittedKeys.clear() }
}
