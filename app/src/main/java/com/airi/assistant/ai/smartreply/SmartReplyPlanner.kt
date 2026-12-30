package com.airi.assistant.ai.smartreply

import com.airi.assistant.ai.QueryType
import com.airi.assistant.ai.ResponseOptimizer
import java.util.Locale

/**
 * One tappable follow-up. [label] is the short text shown on the chip; [prompt] is the full
 * request that is sent (or placed in the composer for editing) when the person taps it.
 */
data class SmartReply(val label: String, val prompt: String)

/**
 * Turns the follow-up prompts produced by [ResponseOptimizer.generateSuggestions] into compact
 * chips. The eligibility rules (sensitive-topic filter, intent gating, language) stay in one
 * place; this layer only adds the presentation form so the chat view model has a single entry point.
 */
object SmartReplyPlanner {

    fun plan(
        userInput: String,
        response: String,
        languageCode: String = Locale.getDefault().language,
        queryType: QueryType = QueryType.SIMPLE,
        recentContext: List<String> = emptyList(),
    ): List<SmartReply> {
        val general = ResponseOptimizer.generateSuggestions(
            userInput = userInput,
            response = response,
            languageCode = languageCode,
            queryType = queryType,
            recentContext = recentContext,
        )
        // The generator owns eligibility (sensitive topics, intent): nothing from it, nothing at all.
        if (general.isEmpty()) return emptyList()
        // What this very answer offers or covers comes first; general follow-ups fill the rest.
        return (ReplyContext.followUps(response) + general)
            .map { prompt -> SmartReply(label = ReplyLabel.shorten(prompt), prompt = prompt) }
            .distinctBy { it.prompt.lowercase(Locale.ROOT) }
            .take(MAX_REPLIES)
    }

    private const val MAX_REPLIES = 3
}

/** Follow-ups read from the answer itself: the choices it offered and the sections it has. No model call. */
object ReplyContext {
    private val CODE_FENCE = Regex("```[\\s\\S]*?```")
    private val HEADING = Regex("^\\s*#{2,4}\\s+(.+)$")
    private val AR_OFFER = Regex("^هل\\s+(?:تود|تريد|ترغب|تفضل|تُفضل|تُفضّل|يمكنني|أقوم)\\s+(?:في\\s+)?(?:أن\\s+)?")
    private val EN_OFFER = Regex(
        "^(?:would you like|do you want|should i|shall i)\\s+(?:me\\s+)?(?:to\\s+)?",
        RegexOption.IGNORE_CASE,
    )
    /** The assistant speaks of itself in an offer; the person asks in the imperative. */
    private val AR_VOICE = listOf(
        "أكتب لك" to "اكتب لي", "أشرح لك" to "اشرح لي", "أعطيك" to "أعطني", "أجهز لك" to "جهّز لي",
        "أقدم لك" to "قدّم لي", "أساعدك" to "ساعدني",
    )

    fun followUps(response: String): List<String> {
        val prose = response.replace(CODE_FENCE, " ")
        return (offers(prose).take(2) + sections(prose)).take(3)
    }

    private fun offers(prose: String): List<String> {
        val last = prose.trim().lines().lastOrNull { it.isNotBlank() }?.replace("*", "")?.replace("`", "") ?: return emptyList()
        if (!last.trimEnd().endsWith("؟") && !last.trimEnd().endsWith("?")) return emptyList()
        val question = last.split(Regex("(?<=[.!])\\s+")).last().trim().trimEnd('؟', '?', ' ')
        val arabic = AR_OFFER.find(question)
        val match = arabic ?: EN_OFFER.find(question) ?: return emptyList()
        val choices = question.substring(match.range.last + 1)
            .split(if (arabic != null) Regex("\\s*[،,]?\\s+أم\\s+(?:أنك\\s+)?(?:(?:ترغب|تريد|تفضل)\\s+(?:في\\s+)?)?") else Regex(",?\\s+or\\s+"))
        return choices.map { it.trim().trimEnd('،', ',') }
            .filter { it.length in 6..110 }
            .map { choice ->
                if (arabic == null) {
                    "Yes, please $choice"
                } else {
                    AR_VOICE.firstOrNull { choice.startsWith(it.first) }
                        ?.let { it.second + choice.removePrefix(it.first) }
                        ?: "نعم، أريد: $choice"
                }
            }
    }

    private fun sections(prose: String): List<String> = prose.lines()
        .mapNotNull { HEADING.find(it)?.groupValues?.get(1) }
        .map { it.replace("*", "").replace("`", "").replace(Regex("^[0-9٠-٩]+[.):]\\s*"), "").trim() }
        .filter { it.length in 3..60 }
        .takeLast(2)
        .map { title ->
            if (title.any { it in '\u0600'..'\u06FF' }) "فصّل لي «$title» مع مثال عملي"
            else "Explain “$title” in more detail with a practical example"
        }
}

/** Builds a short single-line chip label from a full follow-up request. Pure Kotlin. */
object ReplyLabel {

    /** Visual budget: Latin/Arabic characters count 1, CJK characters count 2. */
    const val MAX_WIDTH = 34
    private const val MIN_CLAUSE_WIDTH = 8

    private val CLAUSE_BREAKS = listOf(
        ", ", "، ", "，", "。", "；", "; ", ": ", "：", ". ", "؛ ", "? ", "؟ ",
        " and ", " then ", " y luego ", " ثم ", "并", "然后",
    )
    private val TRAILING_PUNCTUATION = charArrayOf(' ', '.', ',', ';', ':', '،', '؛', '，', '。', '；', '：', '-', '–')

    fun shorten(prompt: String, maxWidth: Int = MAX_WIDTH): String {
        val text = prompt.trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty()) return ""

        var clause = text
        val cutAt = CLAUSE_BREAKS
            .mapNotNull { sep -> text.indexOf(sep).takeIf { it >= 0 }?.let { it to sep } }
            .filter { (index, _) -> width(text.substring(0, index)) >= MIN_CLAUSE_WIDTH }
            .minByOrNull { (index, _) -> index }
        if (cutAt != null) clause = text.substring(0, cutAt.first)
        clause = clause.trimEnd(*TRAILING_PUNCTUATION)

        if (width(clause) <= maxWidth) return clause.ifBlank { text.take(maxWidth) }

        // Too long: keep whole words (or characters, for text without spaces) within the budget.
        var used = 0
        var end = 0
        for ((i, ch) in clause.withIndex()) {
            used += charWidth(ch)
            if (used > maxWidth - 1) break
            end = i + 1
        }
        var head = clause.substring(0, end)
        val lastSpace = head.lastIndexOf(' ')
        if (lastSpace >= MIN_CLAUSE_WIDTH && clause.getOrNull(end) != ' ') head = head.substring(0, lastSpace)
        head = head.trimEnd(*TRAILING_PUNCTUATION)
        return if (head.isBlank()) text.take(maxWidth) else "$head…"
    }

    internal fun width(text: String): Int = text.sumOf { charWidth(it) }

    private fun charWidth(ch: Char): Int = when (Character.UnicodeBlock.of(ch)) {
        Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS,
        Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION,
        Character.UnicodeBlock.HIRAGANA,
        Character.UnicodeBlock.KATAKANA,
        Character.UnicodeBlock.HANGUL_SYLLABLES,
        Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS -> 2
        else -> 1
    }
}


/** The request for, and reading of, follow-ups written by the model from the conversation itself. */
object ModelFollowUps {
    const val SYSTEM_PROMPT =
        "You suggest what the user may ask next. Write exactly 3 follow-up requests, one per line, " +
            "in the language of the user's message, phrased as the user would type them. Each must be a " +
            "concrete next step that names things from this conversation (files, features, results), " +
            "different from the other two, and 40 to 90 characters. Never repeat what was already asked " +
            "or done. No numbering, quotes, markdown or commentary."

    fun prompt(userInput: String, answer: String): String =
        "User message:\n${userInput.take(1_000)}\n\nAssistant answer:\n${answer.takeLast(3_000)}"

    private val MARKER = Regex("^\\s*(?:[-*•]|[0-9٠-٩]+[.)-])\\s*")

    fun parse(raw: String): List<SmartReply> = raw.lines()
        .map { it.replace(MARKER, "").replace("**", "").replace("`", "").trim().trim('"', '«', '»', '“', '”') }
        .filter { it.length in 10..140 && !it.endsWith(':') }
        .distinct()
        .take(3)
        .map { SmartReply(label = ReplyLabel.shorten(it), prompt = it) }
}
