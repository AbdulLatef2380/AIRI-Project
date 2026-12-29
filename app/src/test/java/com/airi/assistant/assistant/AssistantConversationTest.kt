package com.airi.assistant.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantConversationTest {
    @Test fun keepsOnlyTheLatestExchanges() {
        val talk = AssistantConversation(maxExchanges = 2)
        talk.remember("q1", "a1")
        talk.remember("q2", "a2")
        talk.remember("q3", "a3")
        assertEquals(listOf("q2", "a2", "q3", "a3"), talk.history().map { it.content })
        assertEquals("user", talk.history().first().role)
    }

    @Test fun ignoresAFailedExchangeAndBoundsLength() {
        val talk = AssistantConversation(maxCharsPerTurn = 3)
        talk.remember("question", "")
        assertTrue(talk.history().isEmpty())
        talk.remember("question", "answer")
        assertEquals(listOf("que", "ans"), talk.history().map { it.content })
    }

    @Test fun localPromptCarriesHistoryOnlyWhenThereIsSome() {
        val talk = AssistantConversation()
        assertEquals("", talk.localPrompt("now"))
        talk.remember("before", "reply")
        val prompt = talk.localPrompt("now")
        assertTrue(prompt.contains("user: before"))
        assertTrue(prompt.endsWith("now"))
        talk.clear()
        assertEquals("", talk.localPrompt("now"))
    }

    @Test fun spokenReplyFinishesAfterTheLastSentence() {
        val reply = SpokenReply()
        reply.start()
        reply.queued("a")
        reply.queued("b")
        assertFalse(reply.played("a"))
        assertFalse(reply.textEnded())
        assertTrue(reply.played("b"))
        assertFalse(reply.played("b"))
    }

    @Test fun spokenReplyWithNothingLeftFinishesWithTheText() {
        val reply = SpokenReply()
        reply.start()
        reply.queued("a")
        assertFalse(reply.played("a"))
        assertTrue(reply.textEnded())
        assertFalse(reply.textEnded())
    }

    @Test fun lateCallbackFromAnEarlierReplyIsIgnored() {
        val reply = SpokenReply()
        reply.start()
        reply.queued("old")
        reply.start()
        assertFalse(reply.played("old"))
    }
}
