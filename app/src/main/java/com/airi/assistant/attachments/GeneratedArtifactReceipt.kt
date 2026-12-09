package com.airi.assistant.attachments

import com.google.gson.JsonParser

/** Minimal receipt from a successful artifact tool result; never trusts model prose. */
data class GeneratedArtifactReceipt(
    val artifactId: String,
    val fileName: String,
    val mimeType: String,
    val sha256: String,
)

/** Parses only the structured, verified response contract emitted by AIRI artifact tools. */
object GeneratedArtifactReceiptParser {
    private val artifactTools = setOf(
        "generate_presentation", "generate_document", "generate_text_artifact", "generate_spreadsheet",
        "generate_pdf", "generate_website", "generate_app", "generate_image_from_prompt",
        "generate_music_from_prompt", "generate_video_from_prompt", "generate_image", "generate_audio",
        "generate_video", "process_image", "process_audio", "process_video", "compress_files",
    )
    private val idPattern = Regex("[A-Za-z0-9_-]{1,64}")
    private val sha256Pattern = Regex("[a-fA-F0-9]{64}")

    fun parse(toolName: String, output: String): GeneratedArtifactReceipt? {
        if (toolName !in artifactTools || output.length > 16_384) return null
        val json = runCatching { JsonParser.parseString(output).asJsonObject }.getOrNull() ?: return null
        if (runCatching { json.get("verified")?.asBoolean }.getOrNull() != true) return null
        val artifactId = json.string("artifactId") ?: return null
        val fileName = json.string("fileName") ?: return null
        val mimeType = json.string("mimeType") ?: return null
        val sha256 = json.string("sha256") ?: return null
        if (!idPattern.matches(artifactId) || fileName.isBlank() || fileName.length > 180 ||
            fileName.any { it == '/' || it == '\\' || it.isISOControl() } ||
            mimeType.isBlank() || mimeType.length > 128 || !sha256Pattern.matches(sha256)
        ) return null
        return GeneratedArtifactReceipt(artifactId, fileName, mimeType, sha256.lowercase())
    }

    private fun com.google.gson.JsonObject.string(name: String): String? =
        runCatching { get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString }
            .getOrNull()?.takeIf(String::isNotBlank)
}
