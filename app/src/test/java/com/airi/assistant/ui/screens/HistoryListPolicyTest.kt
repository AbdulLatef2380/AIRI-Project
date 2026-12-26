package com.airi.assistant.ui.screens

import com.airi.assistant.memory.dao.ChatSessionSummary
import com.airi.assistant.ui.screens.HistoryListPolicy.Section
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryListPolicyTest {
    private fun at(month: Int, day: Int, hour: Int = 12) =
        LocalDateTime.of(2026, month, day, hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val now = at(12, 25, 7)
    private fun session(id: String, updated: Long, title: String = id, last: String = "", pinned: Boolean = false) =
        ChatSessionSummary(id, title, pinned, updated, updated, last, 1)

    @Test fun sectionsFollowCalendarDaysNotElapsedHours() {
        fun of(ms: Long) = HistoryListPolicy.sectionOf(false, ms, now, ZoneOffset.UTC)
        assertEquals(Section.TODAY, of(at(12, 25, 0)))
        assertEquals(Section.YESTERDAY, of(at(12, 24, 23)))
        assertEquals(Section.LAST_7_DAYS, of(at(12, 19)))
        assertEquals(Section.LAST_30_DAYS, of(at(12, 18)))
        assertEquals(Section.OLDER, of(at(11, 25)))
    }

    @Test fun pinnedComesFirstAndNewestLeadsEachSection() {
        val result = HistoryListPolicy.sections(
            listOf(session("a", at(12, 25, 1)), session("b", at(12, 25, 5)), session("p", at(1, 1), pinned = true)),
            now, ZoneOffset.UTC,
        )
        assertEquals(listOf(Section.PINNED, Section.TODAY), result.map { it.first })
        assertEquals(listOf("b", "a"), result[1].second.map { it.id })
    }

    @Test fun searchIgnoresArabicVariantsAndIncludesContentMatches() {
        val list = listOf(session("1", now, title = "أنشئ آلَة حاسبة"), session("2", now, last = "Gemini"), session("3", now))
        assertEquals(listOf("1"), HistoryListPolicy.search(list, "انشئ اله", emptySet()).map { it.id })
        assertEquals(listOf("2", "3"), HistoryListPolicy.search(list, "gemini", setOf("3")).map { it.id })
        assertEquals(3, HistoryListPolicy.search(list, "  ", emptySet()).size)
    }

    @Test fun previewDropsMarkdown() {
        assertEquals(
            "Title bold link code",
            HistoryListPolicy.preview("## Title\n\n- **bold** [link](https://x.y) `code`"),
        )
    }
}
