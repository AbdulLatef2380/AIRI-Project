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
    private val ARTIFACT_TOOLS = setOf(
        "generate_presentation",
        "generate_document",
        "generate_text_artifact",
        "generate_spreadsheet",
        "generate_pdf",
        "generate_website",
        "generate_app",
        "compress_files",
        "process_image",
        "generate_image",
        "generate_image_from_prompt",
        "process_audio",
        "generate_audio",
        "process_video",
        "generate_video",
        "generate_music_from_prompt",
        "generate_video_from_prompt",
    )

    fun shouldStopExecution(toolName: String, result: ToolDispatcher.ToolResult): Boolean =
        toolName in ARTIFACT_TOOLS && result is ToolDispatcher.ToolResult.Error
}
