package com.airi.assistant.core

/**
 * User-facing evidence derived from a canonical event.
 *
 * This contract is deliberately smaller than developer diagnostics: provider/model,
 * prompts, tool arguments, stack traces, retries and payload hashes are not exposed
 * here. The projector may persist or render this record without granting UI code
 * access to the diagnostic journal.
 */
data class UserEvidenceEntry(
    val eventId: String,
    val taskId: String,
    val taskRunId: String? = null,
    val stepId: String? = null,
    val occurredAt: Long,
    val kind: Kind,
    val title: String,
    val toolName: String? = null,
    val status: Status? = null,
    val result: String? = null,
    val durationMs: Long? = null,
    val stopReason: String? = null,
    val approval: Approval? = null,
    val artifactIds: List<String> = emptyList(),
    val genUiIds: List<String> = emptyList(),
    val outputReference: String? = null,
) {
    enum class Kind { GOAL, PLAN, STEP, TOOL, RESULT, APPROVAL, LIFECYCLE, FAILURE }
    enum class Status { PENDING, RUNNING, WAITING, COMPLETED, FAILED, CANCELLED, RECOVERING }
    enum class Approval { NOT_REQUIRED, PENDING, APPROVED, REJECTED, EXPIRED, CANCELLED }

    companion object {
        fun from(event: CanonicalTaskEvent): UserEvidenceEntry? {
            val taskId = event.taskId ?: return null
            val name = event.eventType.substringAfter('.', event.eventType)
            val kind = when {
                name.contains("tool") -> Kind.TOOL
                name.contains("plan") -> Kind.PLAN
                name.contains("step") -> Kind.STEP
                name.contains("approval") || name.contains("policy") -> Kind.APPROVAL
                name.contains("failed") || name.contains("timeout") -> Kind.FAILURE
                name.contains("completed") || name.contains("result") -> Kind.RESULT
                else -> Kind.LIFECYCLE
            }
            val status = when {
                name.contains("started") || name.contains("requested") -> Status.RUNNING
                name.contains("waiting") -> Status.WAITING
                name.contains("completed") || name.contains("passed") -> Status.COMPLETED
                name.contains("failed") || name.contains("timeout") -> Status.FAILED
                name.contains("cancelled") || name.contains("canceled") -> Status.CANCELLED
                name.contains("recover") -> Status.RECOVERING
                else -> null
            }
            val approval = when {
                name.contains("approval_requested") || name.contains("approval_waiting") -> Approval.PENDING
                name.contains("approval_approved") -> Approval.APPROVED
                name.contains("approval_rejected") -> Approval.REJECTED
                name.contains("approval_expired") -> Approval.EXPIRED
                name.contains("approval_cancelled") -> Approval.CANCELLED
                else -> null
            }
            return UserEvidenceEntry(
                eventId = event.eventId,
                taskId = taskId,
                taskRunId = event.taskRunId,
                stepId = event.stepId,
                occurredAt = event.occurredAt,
                kind = kind,
                title = humanTitle(name),
                toolName = event.actionId?.takeIf { kind == Kind.TOOL },
                status = status,
                result = event.payloadPreview,
                approval = approval,
                outputReference = event.payloadRef,
            )
        }

        private fun humanTitle(value: String): String = value
            .replace('_', ' ')
            .trim()
            .replaceFirstChar { it.uppercase() }
            .take(120)
    }
}
