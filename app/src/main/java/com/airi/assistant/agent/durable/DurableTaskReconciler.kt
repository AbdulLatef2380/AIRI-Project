package com.airi.assistant.agent.durable

import com.google.gson.Gson
import com.google.gson.JsonParseException

/** A checkpoint that explicitly identifies a restart-safe step boundary. */
data class DurableExecutionCheckpoint(
    val schemaVersion: Int,
    val stepId: String,
    val safeToResume: Boolean,
    val continuationData: String = "",
)

/** Checkpoints are opt-in and self-describing; progress strings are never treated as cursors. */
object DurableExecutionCheckpointCodec {
    private const val PREFIX = "airi-checkpoint:v1:"
    private val gson = Gson()

    fun encode(checkpoint: DurableExecutionCheckpoint): String {
        require(checkpoint.schemaVersion == CURRENT_SCHEMA_VERSION)
        require(checkpoint.stepId.isNotBlank())
        return PREFIX + gson.toJson(checkpoint)
    }

    fun decode(value: String): DurableExecutionCheckpoint? {
        if (!value.startsWith(PREFIX)) return null
        val checkpoint = try {
            gson.fromJson(value.removePrefix(PREFIX), DurableExecutionCheckpoint::class.java)
        } catch (_: JsonParseException) {
            return null
        } catch (_: RuntimeException) {
            return null
        } ?: return null
        return checkpoint.takeIf {
            it.schemaVersion == CURRENT_SCHEMA_VERSION && it.stepId.isNotBlank() && it.safeToResume
        }
    }

    const val CURRENT_SCHEMA_VERSION = 1
}

enum class DurableRecoveryDisposition {
    NO_ACTION,
    SAFE_RETRY,
    CONTINUE_FROM_CHECKPOINT,
    WAIT_FOR_EXTERNAL,
    WAIT_FOR_APPROVAL,
    UNKNOWN_SIDE_EFFECT,
    MANUAL_INTERVENTION,
}

data class DurableRecoveryAssessment(
    val taskId: String,
    val disposition: DurableRecoveryDisposition,
    val stepId: String? = null,
    val operationIds: List<String> = emptyList(),
    val reason: String,
)

/**
 * Classifies persisted state before any continuation. It never decides that an
 * opaque prompt or a nonterminal connector intent is safe to replay.
 */
object DurableTaskReconciler {
    fun assess(task: DurableTask): DurableRecoveryAssessment {
        if (task.status == DurableTaskStatus.WAITING_EXTERNAL || task.status == DurableTaskStatus.WAITING_TIMER) {
            return assessment(task, DurableRecoveryDisposition.WAIT_FOR_EXTERNAL, "external-operation-pending")
        }
        if (task.approvals.any { it.status == TaskApprovalStatus.PENDING } ||
            task.approvalContinuations.any { it.status == ApprovalContinuationStatus.PENDING }
        ) {
            return assessment(task, DurableRecoveryDisposition.WAIT_FOR_APPROVAL, "approval-pending")
        }
        val ambiguous = task.operations.filter {
            it.status == DurableOperationStatus.CLAIMED ||
                it.status == DurableOperationStatus.DISPATCHED ||
                it.status == DurableOperationStatus.UNKNOWN
        }
        if (ambiguous.isNotEmpty() || task.externalOperations.any { it.externalStatus == ExternalOperationStatus.UNKNOWN }) {
            return DurableRecoveryAssessment(
                taskId = task.id,
                disposition = DurableRecoveryDisposition.UNKNOWN_SIDE_EFFECT,
                stepId = task.currentStepId,
                operationIds = ambiguous.map { it.operationId } + task.externalOperations
                    .filter { it.externalStatus == ExternalOperationStatus.UNKNOWN }
                    .map { it.operationId },
                reason = "provider-outcome-unknown",
            )
        }
        if (task.checkpointSchemaVersion != DurableExecutionCheckpointCodec.CURRENT_SCHEMA_VERSION) {
            return assessment(task, DurableRecoveryDisposition.MANUAL_INTERVENTION, "unsupported-checkpoint-schema")
        }
        val currentStep = task.currentStepId?.let { id -> task.plan.firstOrNull { it.id == id } }
        if (currentStep?.status == TaskStepStatus.PAUSED) {
            val checkpoint = DurableExecutionCheckpointCodec.decode(task.checkpointData)
            if (checkpoint?.stepId == currentStep.id) {
                return assessment(
                    task,
                    DurableRecoveryDisposition.CONTINUE_FROM_CHECKPOINT,
                    "validated-checkpoint-boundary",
                    currentStep.id,
                )
            }
            return assessment(
                task,
                DurableRecoveryDisposition.MANUAL_INTERVENTION,
                "interrupted-step-has-no-validated-checkpoint",
                currentStep.id,
            )
        }
        val retryableStep = task.plan.firstOrNull { it.status == TaskStepStatus.PENDING }
        if (retryableStep != null || currentStep == null) {
            return assessment(task, DurableRecoveryDisposition.SAFE_RETRY, "no-started-step-to-replay", retryableStep?.id)
        }
        if (currentStep.status == TaskStepStatus.COMPLETED) {
            val next = task.plan.firstOrNull { it.status == TaskStepStatus.PENDING }
            return if (next != null) {
                assessment(task, DurableRecoveryDisposition.SAFE_RETRY, "continue-after-completed-step", next.id)
            } else {
                assessment(task, DurableRecoveryDisposition.NO_ACTION, "all-plan-steps-complete", currentStep.id)
            }
        }
        return assessment(task, DurableRecoveryDisposition.MANUAL_INTERVENTION, "step-state-not-proven-replay-safe", currentStep.id)
    }

    fun requireSafeResume(task: DurableTask, requestedStepId: String?): String? {
        val assessment = assess(task)
        val selected = requestedStepId ?: assessment.stepId
        require(assessment.disposition in setOf(
            DurableRecoveryDisposition.SAFE_RETRY,
            DurableRecoveryDisposition.CONTINUE_FROM_CHECKPOINT,
        )) { "Task requires ${assessment.disposition.name.lowercase()} before resuming: ${assessment.reason}" }
        require(selected != null) { "No safe continuation step is available" }
        require(selected == assessment.stepId) { "Continuation must start at the reconciled step ${assessment.stepId}" }
        return selected
    }

    private fun assessment(
        task: DurableTask,
        disposition: DurableRecoveryDisposition,
        reason: String,
        stepId: String? = task.currentStepId,
    ) = DurableRecoveryAssessment(task.id, disposition, stepId, reason = reason)
}
