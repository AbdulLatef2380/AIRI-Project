package com.airi.assistant.attachments

/**
 * The only definition of which tools create artifacts.
 *
 * Six components used to keep their own hand-written copies of this list (task runtime, failure policy, side-effect
 * policy, completion guard, request planner, tool catalog, receipt parser, permission map). Nothing guaranteed
 * that they agreed, so adding a tool in one place could leave it un-gated in another. Every consumer now reads
 * from here, and [ArtifactToolRegistryTest] checks that each name has a schema and a permission.
 */
object ArtifactToolRegistry {
    /** Text/office documents. */
    val DOCUMENT_TOOLS: Set<String> = setOf("generate_document", "generate_pdf", "generate_spreadsheet", "generate_text_artifact")

    val PRESENTATION_TOOLS: Set<String> = setOf("generate_presentation")

    /** Source projects (not compiled binaries). */
    val SOURCE_PROJECT_TOOLS: Set<String> = setOf("generate_website", "generate_app")

    val ARCHIVE_TOOLS: Set<String> = setOf("compress_files")

    /** Media created from a prompt through a provider. */
    val PROMPT_MEDIA_TOOLS: Set<String> = setOf("generate_image_from_prompt", "generate_video_from_prompt", "generate_music_from_prompt")

    /** Media derived from an existing URI. */
    val PROCESS_MEDIA_TOOLS: Set<String> = setOf(
        "process_image", "generate_image", "process_audio", "generate_audio", "process_video", "generate_video",
    )

    /** Every tool that writes an artifact into the workspace. */
    val ALL: Set<String> = DOCUMENT_TOOLS + PRESENTATION_TOOLS + SOURCE_PROJECT_TOOLS + ARCHIVE_TOOLS +
        PROMPT_MEDIA_TOOLS + PROCESS_MEDIA_TOOLS

    /** Built-ins the catalog treats as "generation" tools for exposure filtering. */
    val GENERATION_BUILTINS: Set<String> = PROMPT_MEDIA_TOOLS + PRESENTATION_TOOLS + DOCUMENT_TOOLS + SOURCE_PROJECT_TOOLS
}
