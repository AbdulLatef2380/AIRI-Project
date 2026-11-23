package com.airi.assistant.core

import java.util.UUID

/** Machine-readable audit evidence only; this record never contains the action payload. */
enum class GovernanceAuditType {
    POLICY_DECISION,
    APPROVAL_REQUESTED,
    APPROVAL_WAITING,
    APPROVAL_APPROVED,
    APPROVAL_REJECTED,
    APPROVAL_EXPIRED,
    APPROVAL_EXECUTED,
    APPROVAL_DECISION_UNAVAILABLE,
}

data class ExecutionGovernanceAudit(
    val type: GovernanceAuditType,
    val decision: String,
    val policyVersion: String = "permission-governance.v1",
    val actorId: String,
    val reasonCode: String,
    val actionId: String = UUID.randomUUID().toString(),
    val executionId: String? = null,
    val sessionId: String? = null,
    val taskId: String? = null,
    val runId: String? = null,
    val stepId: String? = null,
    val approvalId: String? = null,
    val scope: String? = null,
    val expiresAtMs: Long? = null,
    val timestampMs: Long = System.currentTimeMillis(),
) {
    /** Returns only bounded identifiers and stable enum-like values suitable for persistent trace. */
    fun redacted(): ExecutionGovernanceAudit = copy(
        decision = decision.atom(),
        policyVersion = policyVersion.atom(),
        actorId = actorId.identifier(),
        reasonCode = reasonCode.atom(),
        actionId = actionId.identifier(),
        executionId = executionId.identifierOrNull(),
        sessionId = sessionId.identifierOrNull(),
        taskId = taskId.identifierOrNull(),
        runId = runId.identifierOrNull(),
        stepId = stepId.identifierOrNull(),
        approvalId = approvalId.identifierOrNull(),
        scope = scope?.atom(),
        expiresAtMs = expiresAtMs?.takeIf { it > 0L },
        timestampMs = timestampMs.coerceAtLeast(0L),
    )

    private fun String.atom(): String = trim().uppercase().take(80)
        .takeIf { it.matches(ATOM) } ?: "UNSPECIFIED"

    private fun String.identifier(): String = trim().take(160)
        .takeIf { it.matches(IDENTIFIER) } ?: "unknown"

    private fun String?.identifierOrNull(): String? = this?.identifier()

    private companion object {
        val ATOM = Regex("[A-Z0-9_.:-]{1,80}")
        val IDENTIFIER = Regex("[A-Za-z0-9_.:-]{1,160}")
    }
}
