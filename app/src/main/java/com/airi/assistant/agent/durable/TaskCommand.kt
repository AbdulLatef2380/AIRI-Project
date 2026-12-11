package com.airi.assistant.agent.durable

/**
 * Commands accepted from the chat boundary. A composer message can only start a
 * new mission; resuming a durable task requires an explicit command carrying the
 * aggregate version observed by the caller.
 */
sealed interface TaskCommand {
    data class StartNewMission(
        val messageId: Long,
        val sessionId: String,
    ) : TaskCommand

    data class ContinueExistingTask(
        val taskId: String,
        val expectedStateVersion: Long,
        val checkpointId: String?,
    ) : TaskCommand
}

/** Structural validation kept separate from persistence and execution. */
object TaskCommandPolicy {
    fun validate(command: TaskCommand): Boolean = when (command) {
        is TaskCommand.StartNewMission -> command.messageId > 0L && command.sessionId.isNotBlank()
        is TaskCommand.ContinueExistingTask ->
            command.taskId.isNotBlank() && command.expectedStateVersion >= 0L
    }
}
