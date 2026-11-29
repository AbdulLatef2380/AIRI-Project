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
    ): List<SmartReply> =
        ResponseOptimizer.generateSuggestions(
            userInput = userInput,
            response = response,
            languageCode = languageCode,
            queryType = queryType,
            recentContext = recentContext,
        )
            .map { prompt -> SmartReply(label = ReplyLabel.shorten(prompt), prompt = prompt) }
            .distinctBy { it.label.lowercase(Locale.ROOT) }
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
