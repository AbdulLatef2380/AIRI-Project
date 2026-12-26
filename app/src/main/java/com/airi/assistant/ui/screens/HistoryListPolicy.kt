package com.airi.assistant.ui.screens

import com.airi.assistant.memory.dao.ChatSessionSummary
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Pure list rules of the conversation history: date sections, search and preview text. */
internal object HistoryListPolicy {
    enum class Section { PINNED, TODAY, YESTERDAY, LAST_7_DAYS, LAST_30_DAYS, OLDER }

    fun sectionOf(pinned: Boolean, updatedAt: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Section {
        if (pinned) return Section.PINNED
        val days = ChronoUnit.DAYS.between(date(updatedAt, zone), date(nowMs, zone))
        return when {
            days <= 0 -> Section.TODAY
            days == 1L -> Section.YESTERDAY
            days < 7 -> Section.LAST_7_DAYS
            days < 30 -> Section.LAST_30_DAYS
            else -> Section.OLDER
        }
    }

    fun sections(
        sessions: List<ChatSessionSummary>,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<Pair<Section, List<ChatSessionSummary>>> {
        val grouped = sessions.sortedByDescending { it.updatedAt }
            .groupBy { sectionOf(it.isPinned, it.updatedAt, nowMs, zone) }
        return Section.entries.mapNotNull { section -> grouped[section]?.let { section to it } }
    }

    /** [contentMatches] holds sessions whose stored messages matched in the database. */
    fun search(
        sessions: List<ChatSessionSummary>,
        query: String,
        contentMatches: Set<String>,
    ): List<ChatSessionSummary> {
        val needle = fold(query.trim())
        if (needle.isEmpty()) return sessions
        return sessions.filter {
            it.id in contentMatches ||
                needle in fold(it.title) ||
                needle in fold(it.lastMessage.orEmpty())
        }
    }

    /** Case, Arabic diacritics and common letter variants do not affect matching. */
    fun fold(text: String): String = buildString(text.length) {
        for (char in text) {
            when (char) {
                in '\u064B'..'\u065F', '\u0670', '\u0640' -> Unit
                'أ', 'إ', 'آ' -> append('ا')
                'ى' -> append('ي')
                'ة' -> append('ه')
                else -> append(char.lowercaseChar())
            }
        }
    }

    /** One readable line from a stored message: Markdown markers and line breaks removed. */
    fun preview(message: String): String = message
        .take(400)
        .replace(Regex("```[A-Za-z0-9]*"), " ")
        .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        .replace(Regex("(?m)^\\s{0,3}(#{1,6}|>|[-*+]|\\d+\\.)\\s+"), "")
        .replace(Regex("\\*\\*|__|~~|`|\\*"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun date(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
}
