package com.airi.assistant.ui.viewmodel

import com.airi.assistant.ui.viewmodel.PriorConversationProjection.RawTurn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PriorConversationProjectionTest {
    @Test
    fun answeredTurnsAreLeftUntouched() {
        val turns = PriorConversationProjection.project(
            listOf(RawTurn("user", "hello"), RawTurn("assistant", "hi"))
        )

        assertEquals(listOf("hello", "hi"), turns.map { it.content })
    }

    @Test
    fun unansweredUserTurnsAreMarkedIncludingTheTrailingOne() {
        val turns = PriorConversationProjection.project(
            listOf(
                RawTurn("user", "make a calculator"),
                RawTurn("user", "can you not?"),
                RawTurn("assistant", "sure"),
                RawTurn("user", "what are your abilities"),
            )
        )

        assertTrue(turns[0].content.startsWith(PriorConversationProjection.UNANSWERED_PREFIX))
        assertTrue(turns[1].content.startsWith(PriorConversationProjection.UNANSWERED_PREFIX).not())
        assertEquals("sure", turns[2].content)
        assertTrue(turns[3].content.startsWith(PriorConversationProjection.UNANSWERED_PREFIX))
    }

    @Test
    fun earlierAttachmentIsNamedAsNotResent() {
        val json = """[{"file_name":"a.jpg","kind":"IMAGE","display_name":"secret-name.jpg","mime_type":"image/jpeg","size_bytes":10}]"""

        val turns = PriorConversationProjection.project(
            listOf(RawTurn("user", "analyze the image", json), RawTurn("assistant", "failed"))
        )

        assertTrue(turns[0].content.contains("image (image/jpeg)"))
        assertTrue(turns[0].content.contains("NOT included"))
        assertFalse(turns[0].content.contains("secret-name"))
    }

    @Test
    fun noteIsAbsentForMissingOrMalformedAttachmentJson() {
        assertNull(PriorConversationProjection.attachmentNote(null))
        assertNull(PriorConversationProjection.attachmentNote("not json"))
        assertNull(PriorConversationProjection.attachmentNote("[]"))
    }

    @Test
    fun nonChatRolesAreDropped() {
        val turns = PriorConversationProjection.project(
            listOf(RawTurn("system", "rules"), RawTurn("tool", "x"), RawTurn("user", "q"), RawTurn("assistant", "a"))
        )

        assertEquals(2, turns.size)
    }
}
