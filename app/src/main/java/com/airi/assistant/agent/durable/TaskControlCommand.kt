package com.airi.assistant.agent.durable

/** Explicit task-control intent emitted by task UI; version is part of the command. */
sealed interface TaskControlCommand {
    val taskId: String
    val expectedStateVersion: Long

    data class Pause(
        override val taskId: String,
        override val expectedStateVersion: Long,
    ) : TaskControlCommand

    data class Resume(
        override val taskId: String,
        override val expectedStateVersion: Long,
    ) : TaskControlCommand

    data class Cancel(
        override val taskId: String,
        override val expectedStateVersion: Long,
    ) : TaskControlCommand
}

sealed interface TaskControlDecision {
    data object Accepted : TaskControlDecision
    data class Rejected(val reason: TaskControlRejection) : TaskControlDecision
}

enum class TaskControlRejection {
    TASK_NOT_FOUND,
    STALE_STATE_VERSION,
    INVALID_TRANSITION,
    APPROVAL_MUST_BE_RESOLVED,
    AMBIGUOUS_SIDE_EFFECT,
}

/** Pure policy gate; persistence and execution stay in DurableTaskManager. */
object TaskControlCommandGate {
    fun decide(command: TaskControlCommand, task: DurableTask?): TaskControlDecision {
        if (task == null || task.id != command.taskId) {
            return TaskControlDecision.Rejected(TaskControlRejection.TASK_NOT_FOUND)
        }
        if (command.expectedStateVersion != task.stateVersion) {
            return TaskControlDecision.Rejected(TaskControlRejection.STALE_STATE_VERSION)
        }
        return when (command) {
            is TaskControlCommand.Pause -> if (task.status == DurableTaskStatus.RUNNING) {
                TaskControlDecision.Accepted
            } else TaskControlDecision.Rejected(TaskControlRejection.INVALID_TRANSITION)
            is TaskControlCommand.Cancel -> if (!task.isTerminal) {
                TaskControlDecision.Accepted
            } else TaskControlDecision.Rejected(TaskControlRejection.INVALID_TRANSITION)
            is TaskControlCommand.Resume -> when {
                task.status !in setOf(
                    DurableTaskStatus.PAUSED,
                    DurableTaskStatus.READY_FOR_CONTINUATION,
                ) -> TaskControlDecision.Rejected(TaskControlRejection.INVALID_TRANSITION)
                task.pauseReason == TaskPauseReason.APPROVAL || task.approvalContinuations.any {
                    it.status == ApprovalContinuationStatus.PENDING || it.status == ApprovalContinuationStatus.CLAIMED
                } -> TaskControlDecision.Rejected(TaskControlRejection.APPROVAL_MUST_BE_RESOLVED)
                task.operations.any { it.status in setOf(DurableOperationStatus.CLAIMED, DurableOperationStatus.UNKNOWN) } ||
                    task.externalOperations.any { it.externalStatus == ExternalOperationStatus.UNKNOWN } ->
                    TaskControlDecision.Rejected(TaskControlRejection.AMBIGUOUS_SIDE_EFFECT)
                else -> TaskControlDecision.Accepted
            }
        }
    }
}

sealed interface TaskControlCommandResult {
    data object Applied : TaskControlCommandResult
    data class Rejected(val reason: TaskControlRejection) : TaskControlCommandResult
    data object PersistenceFailed : TaskControlCommandResult
}
