package com.airi.assistant.domain

import com.airi.assistant.domain.intent.ConversationIntentDetector

/** Durable ownership of a session title. Stored as a string in Room for migration safety. */
enum class ConversationTitleSource { DEFAULT, AUTO, MANUAL }

data class ConversationAttachmentSummary(
    val kind: String,
    val name: String = "",
)

data class ConversationTitleContext(
    val firstUserRequest: String,
    val firstAssistantResponse: String = "",
    val attachments: List<ConversationAttachmentSummary> = emptyList(),
    val language: String? = null,
)

/**
 * Local-only, context-aware conversation title policy.
 *
 * It intentionally does not call a cloud provider. A title is low-value metadata
 * and must never cause conversation content to leave the device. The context API
 * leaves room for an optional on-device generator later, while this deterministic
 * policy remains the safe fallback.
 */
object ConversationTitlePolicy {
    private const val MAX_CHARS = 60
    private const val MAX_WORDS = 9
    private const val MIN_MEANINGFUL_CHARS = 8
    private const val ATTACHMENT_MARKER = "\\[(?:image|photo|file|document|video|audio)\\s*:[^]]*]"

    private val urls = Regex("https?://\\S+|www\\.\\S+", RegexOption.IGNORE_CASE)
    private val markdown = Regex("[*_`#>~]+")
    private val whitespace = Regex("\\s+")
    private val attachmentMarker = Regex(ATTACHMENT_MARKER, RegexOption.IGNORE_CASE)

    fun generate(input: String): String = generate(ConversationTitleContext(input))

    fun generate(context: ConversationTitleContext): String {
        val request = normalize(stripAttachmentMarkers(context.firstUserRequest))
        val attachment = context.attachments.firstOrNull()
        if (request.isBlank() && attachment == null) return "محادثة جديدة"

        val arabic = context.language.equals("ar", true) ||
            (context.language == null && (request.any { it in '\u0600'..'\u06FF' } || request.isBlank() && attachment != null))
        val lower = request.lowercase()
        val action = detectAction(lower, request)
        val subject = detectSubject(lower, request, attachment)

        val title = when {
            action == Action.GREETING -> if (arabic) "تبادل تحايا" else "Friendly greeting"
            request.isBlank() && attachment != null -> attachmentOnlyTitle(attachment, arabic)
            action == Action.CREATE && subject == Subject.IMAGE -> if (arabic) "إنشاء صورة" else "Create an image"
            action == Action.ANALYZE && subject == Subject.IMAGE -> if (arabic) "تحليل صورة" else "Analyze an image"
            action == Action.CREATE && subject == Subject.PDF -> if (arabic) "إنشاء ملف PDF" else "Create a PDF"
            action == Action.ANALYZE && subject == Subject.FILE -> if (arabic) "تحليل الملف" else "Analyze the file"
            action == Action.EXPLAIN && subject == Subject.GITHUB -> if (arabic) "شرح GitHub" else "Explain GitHub"
            action == Action.CODE_REVIEW -> if (arabic) "مراجعة الكود" else "Review code"
            action == Action.FIX -> if (arabic) "إصلاح خطأ برمجي" else "Fix a coding error"
            action == Action.CREATE && subject == Subject.WEBSITE -> if (arabic) "إنشاء موقع ويب" else "Create a website"
            else -> removeRequestPrefix(request).ifBlank { attachmentOnlyTitle(attachment, arabic) }
        }
        return limit(title)
    }

    fun isMeaningfulTitleSource(input: String): Boolean {
        val cleaned = normalize(stripAttachmentMarkers(input))
        if (cleaned.length < MIN_MEANINGFUL_CHARS) return false
        if (ConversationIntentDetector.isGreeting(cleaned)) return false
        return cleaned.lowercase() !in setOf(
            "ok", "okay", "yes", "no", "thanks", "thank you",
            "نعم", "لا", "شكرا", "شكرًا", "تمام", "حسنا", "حسنًا", "موافق"
        )
    }

    fun iconKey(input: String): String {
        val cleaned = normalize(stripAttachmentMarkers(input))
        val lower = cleaned.lowercase()
        return when {
            ConversationIntentDetector.isGreeting(cleaned) -> "greeting"
            lower.contains("image") || lower.contains("photo") || lower.contains("picture") || lower.contains("صورة") -> "image"
            lower.contains("github") || lower.contains("repository") || lower.contains("repo") || lower.contains("مستودع") -> "code"
            lower.contains("gmail") || lower.contains("email") || lower.contains("بريد") -> "mail"
            lower.contains("terminal") || lower.contains("shell") || lower.contains("command") || lower.contains("طرفية") -> "terminal"
            lower.contains("gradle") || lower.contains("kotlin") || lower.contains("compile") || lower.contains("خطأ") -> "bug"
            lower.contains("pdf") || lower.contains("document") || lower.contains("ملف") -> "document"
            lower.contains("schedule") || lower.contains("scheduled") || lower.contains("مجدول") || lower.contains("جدول") -> "calendar"
            lower.contains("website") || lower.contains("web page") || lower.contains("موقع") || lower.contains("صفحة") -> "language"
            lower.contains("search") || lower.contains("ابحث") || lower.contains("بحث") -> "search"
            lower.contains("memory") || lower.contains("remember") || lower.contains("ذاكرة") -> "memory"
            else -> "chat"
        }
    }

    fun normalize(input: String): String = input
        .replace(urls, "")
        .replace(markdown, "")
        .replace(Regex("\\[[^]]*]\\(.*?\\)"), "")
        .replace(whitespace, " ")
        .trim(' ', '.', ',', ':', ';', '-', '—', '؟', '?', '!')

    fun stripAttachmentMarkers(input: String): String = input.replace(attachmentMarker, " ")

    private enum class Action { GREETING, CREATE, ANALYZE, EXPLAIN, CODE_REVIEW, FIX, OTHER }
    private enum class Subject { IMAGE, PDF, FILE, GITHUB, WEBSITE, OTHER }

    private fun detectAction(lower: String, original: String): Action = when {
        ConversationIntentDetector.isGreeting(original) -> Action.GREETING
        Regex("\\b(create|generate|make|build|design|draw)\\b").containsMatchIn(lower) ||
            listOf("أنشئ", "انشئ", "اصنع", "صمم", "ولّد", "ولد", "إنشاء", "توليد", "صورة لي").any(lower::contains) -> Action.CREATE
        Regex("\\b(analy[sz]e|inspect|read|parse|extract)\\b").containsMatchIn(lower) ||
            listOf("حلل", "حلّل", "افحص", "اقرأ", "استخرج", "تحليل").any(lower::contains) -> Action.ANALYZE
        Regex("\\b(explain|describe|what is)\\b").containsMatchIn(lower) ||
            listOf("اشرح", "فسر", "وضّح", "وضح").any(lower::contains) -> Action.EXPLAIN
        Regex("\\b(review|refactor)\\b").containsMatchIn(lower) ||
            listOf("مراجعة", "راجع").any(lower::contains) -> Action.CODE_REVIEW
        Regex("\\b(fix|debug|repair|resolve)\\b").containsMatchIn(lower) ||
            listOf("صلح", "أصلح", "اصلح", "إصلاح", "خطأ").any(lower::contains) -> Action.FIX
        else -> Action.OTHER
    }

    private fun detectSubject(lower: String, original: String, attachment: ConversationAttachmentSummary?): Subject = when {
        lower.contains("image") || lower.contains("photo") || lower.contains("picture") || original.contains("صورة") -> Subject.IMAGE
        lower.contains("pdf") || original.contains("pdf", true) -> Subject.PDF
        lower.contains("github") || lower.contains("repository") || lower.contains("repo") || original.contains("مستودع") -> Subject.GITHUB
        lower.contains("website") || lower.contains("web page") || original.contains("موقع") || original.contains("صفحة") -> Subject.WEBSITE
        attachment != null -> Subject.FILE
        lower.contains("file") || lower.contains("document") || original.contains("ملف") || original.contains("مستند") -> Subject.FILE
        else -> Subject.OTHER
    }

    private fun attachmentOnlyTitle(attachment: ConversationAttachmentSummary?, arabic: Boolean): String {
        val kind = attachment?.kind?.lowercase().orEmpty()
        return when {
            kind.contains("image") || kind.contains("photo") -> if (arabic) "مرفق صورة" else "Image attachment"
            kind.contains("pdf") -> if (arabic) "مرفق PDF" else "PDF attachment"
            else -> if (arabic) "مرفق ملف" else "File attachment"
        }
    }

    private fun removeRequestPrefix(value: String): String {
        val prefixes = listOf("أريد منك", "اريد منك", "ساعدني في", "ساعدني على", "هل يمكنك", "من فضلك", "قم ب", "قم بـ", "أحتاج إلى", "احتاج الى", "please", "can you", "could you", "help me", "i want you to", "i need you to", "build me")
        return prefixes.firstOrNull { value.startsWith(it, ignoreCase = true) }
            ?.let { value.removePrefix(it).trimStart(' ', ':', '-', '—') }
            ?.ifBlank { value } ?: value
    }

    private fun limit(value: String): String {
        val words = value.split(whitespace).filter(String::isNotBlank).take(MAX_WORDS)
        val compact = words.joinToString(" ")
        if (compact.length <= MAX_CHARS) return compact
        return compact.take(MAX_CHARS).substringBeforeLast(' ').ifBlank { compact.take(MAX_CHARS) }
    }
}
