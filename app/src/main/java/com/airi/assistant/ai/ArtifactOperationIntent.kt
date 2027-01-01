package com.airi.assistant.ai

/**
 * Which tools that transform existing files the request names: archive, resize, trim.
 *
 * These are not "generation" capabilities, so nothing targeted them and the tool catalog never showed
 * them to the model: a request for a ZIP file could not be carried out at all.
 */
object ArtifactOperationIntent {
    private val phrases: Map<String, List<String>> = mapOf(
        "compress_files" to listOf(
            "zip", "ملف مضغوط", "ارشيف", "أرشيف", "اضغط الملف", "اضغط هذه الملفات", "ضغط الملفات",
            "compress files", "compress the files",
        ),
        "process_image" to listOf(
            "صغر الصورة", "غير حجم الصورة", "تغيير حجم الصورة", "اضغط الصورة", "resize", "compress the image",
            "compress image",
        ),
        "process_audio" to listOf("قص الصوت", "قص المقطع الصوتي", "trim audio", "trim the audio"),
        "process_video" to listOf("قص الفيديو", "trim video", "trim the video"),
    ).mapValues { (_, values) -> values.map(::words) }

    /** Starts the metadata line of each attached file. Text after it is not the user's own request. */
    private const val ATTACHMENT_MARKER = "[Attachment metadata:"
    private val attachmentType = Regex("\\[Attachment metadata: name=.*?; type=\"([^\"]+)\"")

    /*
     * With a file attached, its type already says what is being worked on, so the verb alone is enough:
     * "قص أول 10 ثواني" names no audio, and "اضغطه" names no file.
     */
    private val archiveVerbs = list("zip", "ملف مضغوط", "مضغوط", "ارشيف", "اضغط", "اضغطه", "اضغطها", "ضغط", "compress", "archive")
    private val resizeVerbs = list("صغر", "صغرها", "حجم", "اضغط", "اضغطها", "ضغط", "resize", "compress", "shrink")
    private val trimVerbs = list("قص", "قصه", "قصها", "اقتطع", "اقطع", "قطع", "trim", "cut")

    fun requestedTools(request: String): Set<String> {
        val own = request.substringBefore(CapabilityIntentDetector.QUOTED_DATA_MARK)
        val text = words(own.substringBefore(ATTACHMENT_MARKER))
        val named = phrases.filterValues { values -> values.any { it in text } }.keys
        val attached = attachmentType.findAll(own)
            .mapNotNull { toolForAttachment(text, it.groupValues[1]) }
            .toSet()
        return named + attached
    }

    /**
     * The on-device tool that carries out [request] on an attached file of [mimeType], or null. Such a file
     * is read by the tool on the phone, so the chat model does not have to understand its format.
     */
    fun attachmentTool(request: String, mimeType: String): String? =
        toolForAttachment(words(request.substringBefore(ATTACHMENT_MARKER)), mimeType)

    private fun toolForAttachment(text: String, mimeType: String): String? {
        fun asks(verbs: List<String>) = verbs.any { it in text }
        val mime = mimeType.lowercase()
        return when {
            mime.startsWith("image") && asks(list("zip", "ملف مضغوط", "ارشيف")) -> "compress_files"
            mime.startsWith("image") -> "process_image".takeIf { asks(resizeVerbs) }
            mime.startsWith("audio") && asks(trimVerbs) -> "process_audio"
            mime.startsWith("video") && asks(trimVerbs) -> "process_video"
            else -> "compress_files".takeIf { asks(archiveVerbs) }
        }
    }

    private fun list(vararg values: String): List<String> = values.map(::words)

    /** Padded, so that "zip" does not match inside another word. */
    private fun words(value: String): String = CapabilityIntentDetector.normalize(value)
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter(String::isNotEmpty)
        .joinToString(" ", prefix = " ", postfix = " ")
}
