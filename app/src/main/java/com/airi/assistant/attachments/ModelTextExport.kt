package com.airi.assistant.attachments

import com.airi.assistant.core.ServiceLocator
import kotlinx.coroutines.CancellationException

/** Builds the requested file from the reply of a model that cannot call tools. */
object ModelTextExport {
    private val fence = Regex("```[^\\n]*\\n([\\s\\S]*?)```")

    /** The file body inside [reply], or null when the reply is not document content (e.g. a refusal). */
    fun body(reply: String): String? {
        fence.findAll(reply).map { it.groupValues[1].trim() }.maxByOrNull { it.length }
            ?.takeIf { it.isNotBlank() }?.let { return it }
        val structured = reply.lines().count { val l = it.trim(); l.startsWith("#") || l == "---" || l.startsWith("|") }
        return reply.trim().takeIf { structured >= 2 }
    }

    fun extension(request: String): String {
        val r = request.lowercase()
        // English names match whole words only: "excellent" is not Excel and "password" is not Word.
        fun has(vararg words: String) = words.any { word ->
            if (word.first() in 'a'..'z') Regex("(?<![a-z])$word(?![a-z])").containsMatchIn(r) else word in r
        }
        return when {
            has("pptx", "powerpoint", "بوربوينت") -> "pptx"
            has("xlsx", "excel", "اكسل", "إكسل") -> "xlsx"
            has("docx", "word", "وورد") -> "docx"
            has("pdf") -> "pdf"
            has("presentation", "slides", "تقديمي", "شرائح") -> "pptx"
            else -> "docx"
        }
    }

    suspend fun export(sessionId: String, request: String, reply: String): String? {
        val content = body(reply) ?: return null
        return try {
            val service = GeneratedArtifactService(ServiceLocator.artifactManager)
            val ext = extension(request)
            val file = if (ext == "pptx") service.generatePresentation(sessionId, "airi-presentation.pptx", content)
            else service.generateDocument(sessionId, "airi-document.$ext", content)
            val header = if (request.any { it in '\u0600'..'\u06FF' }) "أنشأت الملف على جهازك:" else "I created the file on your device:"
            "$header ${file.markdown()}\n\n```text\n$content\n```"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("AIRI", "MODEL_TEXT_EXPORT_FAILED ${e.javaClass.simpleName}")
            null
        }
    }
}
