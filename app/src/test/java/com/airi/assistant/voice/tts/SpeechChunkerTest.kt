package com.airi.assistant.voice.tts

import com.airi.assistant.voice.VoiceExperiencePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeechChunkerTest {
    private fun stream(text: String): List<String> {
        val chunker = SpeechChunker()
        val out = text.map { it.toString() }.flatMap { chunker.append(it) } + chunker.flush()
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }

    @Test
    fun numbersAndUrlsStayWhole() {
        assertEquals(listOf("Pi is 3.14 of 1,000 at https://a.example.com/x now"),
            stream("Pi is 3.14 of 1,000 at https://a.example.com/x now"))
    }

    @Test
    fun arabicPunctuationEndsChunks() {
        assertEquals(listOf("كيف حالك؟", "تمام،", "الحمد لله."), stream("كيف حالك؟ تمام، الحمد لله."))
    }

    @Test
    fun codeBlocksAreNeverSpoken() {
        assertEquals(listOf("Run this:", "Done."), stream("Run this:\n```\nrm x. y\n```\nDone."))
        assertEquals(listOf("Code:"), stream("Code:\n```\nunclosed. "))
    }

    @Test
    fun budgetAppliesToTheWholeTurn() {
        val budget = SpeechBudget()
        val style = VoiceExperiencePolicy.ResponseStyle.CONCISE
        repeat(style.maxSentences) { assertTrue(budget.admit("One. ", "One.", style)) }
        assertFalse(budget.admit("Two. ", "Two.", style))
        budget.reset()
        assertTrue(budget.admit("Two. ", "Two.", style))
    }
}
