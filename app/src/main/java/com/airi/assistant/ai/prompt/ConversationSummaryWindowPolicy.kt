package com.airi.assistant.ai.prompt

import com.airi.assistant.memory.entity.ChatMessage

/**
 * Selects the uncovered prefix of a session to fold into its accepted summary.
 * The coverage marker is an index into the append-only session history, not the
 * count of messages in the latest incremental batch.
 */
internal object ConversationSummaryWindowPolicy {
    const val RECENT_MESSAGES = 12

    /** Uncovered older messages needed before another summary is worth a model run. */
    const val MIN_BATCH_MESSAGES = 8

    /** Mirrors the per-turn cap in ConversationSummarizer's transcript. */
    private const val MAX_CHARS_PER_TURN = 800
    private const val TURN_LABEL_CHARS = 12

    data class Plan(
        val previousSummary: String,
        val olderTurns: List<ChatMessage>,
        val coverageThrough: Int,
    ) {
        val shouldSummarize: Boolean get() = olderTurns.isNotEmpty()
    }

    fun select(
        history: List<ChatMessage>,
        previousSummary: String,
        coveredThrough: Int,
        recentMessages: Int = RECENT_MESSAGES,
        minBatchMessages: Int = 1,
        maxBatchChars: Int = Int.MAX_VALUE,
    ): Plan {
        val foldThrough = (history.size - recentMessages.coerceAtLeast(0)).coerceAtLeast(0)
        // A coverage marker beyond the current history can only belong to stale
        // data (e.g. a restored session id). Drop that summary rather than
        // silently hiding messages in the new session.
        if (coveredThrough < 0 || coveredThrough > history.size) {
            return batch("", history, 0, foldThrough, minBatchMessages, maxBatchChars)
        }
        val alreadyCovered = coveredThrough.coerceAtMost(foldThrough)
        return batch(
            previousSummary, history, alreadyCovered, foldThrough, minBatchMessages,
            // The previous summary shares the same prompt as the new turns.
            (maxBatchChars - previousSummary.length).coerceAtLeast(0),
        )
    }

    private fun batch(
        previousSummary: String,
        history: List<ChatMessage>,
        from: Int,
        through: Int,
        minMessages: Int,
        maxChars: Int,
    ): Plan {
        if (through - from < minMessages.coerceAtLeast(1)) {
            return Plan(previousSummary, emptyList(), from)
        }
        var end = from
        var used = 0L
        while (end < through) {
            used += history[end].content.length.coerceAtMost(MAX_CHARS_PER_TURN) + TURN_LABEL_CHARS
            // Always take one turn so a long message can never stall coverage.
            if (end > from && used > maxChars) break
            end++
        }
        return Plan(previousSummary, history.subList(from, end), end)
    }
}
