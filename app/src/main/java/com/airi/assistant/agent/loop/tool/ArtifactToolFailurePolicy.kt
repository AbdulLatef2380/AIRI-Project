package com.airi.assistant.agent.loop.tool

/**
 * Failure boundary for artifact-producing tools.
 *
 * An artifact generation failure is terminal for the current execution: retrying
 * through another model turn can repeat an external provider request and, more
 * importantly, can ask for the same approval again. A new user request is the
 * only place where the operation may be attempted again.
 */
object ArtifactToolFailurePolicy {
    private val PRE_EXECUTION_CODES = setOf(
        ToolErrorCodes.INVALID_ARGUMENT,
        ToolErrorCodes.PERMISSION_DENIED,
        ToolErrorCodes.NOT_CONNECTED,
        ToolErrorCodes.AUTH_REQUIRED,
        ToolErrorCodes.MEDIA_GENERATION_UNSUPPORTED,
        ToolErrorCodes.MEDIA_GENERATION_CLOUD_DISABLED,
        ToolErrorCodes.MEDIA_GENERATION_KEY_MISSING,
    )

    private val ARTIFACT_TOOLS = com.airi.assistant.attachments.ArtifactToolRegistry.ALL

    fun shouldStopExecution(toolName: String, result: ToolDispatcher.ToolResult): Boolean =
        toolName in ARTIFACT_TOOLS && result is ToolDispatcher.ToolResult.Error

    /** Preflight failures happen before provider/file output can be created. */
    fun mayHavePartialOutput(result: ToolDispatcher.ToolResult): Boolean =
        (result as? ToolDispatcher.ToolResult.Error)?.code !in PRE_EXECUTION_CODES
}
