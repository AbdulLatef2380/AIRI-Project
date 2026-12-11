package com.airi.assistant.agent.durable

/**
 * Application boundary for Chat-owned durable tasks.
 *
 * Chat observes task projections and submits these commands; it does not decide
 * how a task is persisted, resumed, or scheduled. A new composer turn starts a
 * foreground run, while Continue always goes through the taskId/version gate.
 */
class ChatTaskCommandBoundary(
    private val manager: DurableTaskManager,
) {
    /**
     * Explicit new-mission entry point. The task must be owned by the message
     * named by the command; this prevents a caller from silently reusing a
     * paused task while presenting a new chat turn.
     */
    fun startNewMission(
        command: TaskCommand.StartNewMission,
        task: DurableTask,
        runId: String,
        stepId: String,
    ): Boolean {
        if (!TaskCommandPolicy.validate(command) || task.sourceMessageId != command.messageId) return false
        return startNewMission(task, runId, stepId)
    }

    fun startNewMission(task: DurableTask, runId: String, stepId: String): Boolean {
        if (task.status != DurableTaskStatus.QUEUED) return false
        // Registration is the durable ownership admission point. A failed
        // persistence write must never be followed by beginRun or exposed as a
        // usable execution context.
        if (manager.registerInProcess(task) != task.id) return false
        return manager.beginRun(task.id, runId, stepId)
    }

    fun continueExistingTask(
        command: TaskContinuityCommand.ContinueExistingTask,
        runId: String,
    ): TaskContinuityCommandExecutor.Result =
        manager.executeContinuityCommand(command, runId)

    /**
     * Explicit continuation adapter for callers that do not carry a message
     * body. The legacy command executor still receives a stable synthetic
     * boundary ID; it is never treated as a new user message.
     */
    fun continueExistingTask(
        command: TaskCommand.ContinueExistingTask,
        runId: String,
    ): TaskContinuityCommandExecutor.Result {
        if (!TaskCommandPolicy.validate(command)) {
            return TaskContinuityCommandExecutor.Result.Rejected(RejectionReason.EMPTY_MESSAGE_ID)
        }
        return continueExistingTask(
            TaskContinuityCommand.ContinueExistingTask(
                messageId = "task-continuation:${command.taskId}:${command.checkpointId.orEmpty()}",
                taskId = command.taskId,
                expectedStateVersion = command.expectedStateVersion,
            ),
            runId,
        )
    }

    fun pauseForUser(taskId: String, reason: String = "chat-user-stop"): Boolean =
        manager.pauseForUser(taskId, reason)
}
