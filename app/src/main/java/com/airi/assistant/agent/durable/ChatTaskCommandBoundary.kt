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

    fun pauseForUser(taskId: String, reason: String = "chat-user-stop"): Boolean =
        manager.pauseForUser(taskId, reason)
}
