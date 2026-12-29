package com.airi.assistant.agent.loop.tool

/**
 * Recovery boundary for artifact-producing tools.
 *
 * A failed artifact tool never ends the run: the model receives the error and can repair the
 * arguments, use another route, or explain. What is limited is calling the SAME tool again,
 * so a billed provider request or an approval prompt is not repeated.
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

    /**
     * True when this tool must not be dispatched again in the current run.
     * [failures] counts this tool's failures in the run, including [result].
     */
    fun shouldBlockRetry(toolName: String, result: ToolDispatcher.ToolResult.Error, failures: Int): Boolean =
        when {
            toolName !in ARTIFACT_TOOLS -> false
            result.approval != null || ToolErrorCodes.isUserActionRequired(result.code) -> true
            result.code == ToolErrorCodes.INVALID_ARGUMENT -> failures >= MAX_ARGUMENT_FAILURES
            // A provider may already have accepted (and billed) the request.
            toolName in com.airi.assistant.attachments.ArtifactToolRegistry.PROMPT_MEDIA_TOOLS &&
                mayHavePartialOutput(result) -> true
            else -> failures >= MAX_LOCAL_FAILURES
        }

    private const val MAX_ARGUMENT_FAILURES = 3
    private const val MAX_LOCAL_FAILURES = 2

    fun isArtifactTool(toolName: String): Boolean = toolName in ARTIFACT_TOOLS

    /** Preflight failures happen before provider/file output can be created. */
    fun mayHavePartialOutput(result: ToolDispatcher.ToolResult): Boolean =
        (result as? ToolDispatcher.ToolResult.Error)?.code !in PRE_EXECUTION_CODES
}
