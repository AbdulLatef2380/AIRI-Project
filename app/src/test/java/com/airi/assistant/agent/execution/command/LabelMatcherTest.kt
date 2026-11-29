package com.airi.assistant.agent.execution.command

import com.airi.assistant.agent.execution.command.LabelMatcher.Candidate
import com.airi.assistant.agent.execution.command.LabelMatcher.Pick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LabelMatcherTest {
    private fun c(id: Int, vararg labels: String) = Candidate(id, labels.toList())

    @Test fun exactBeatsPrefixBeatsSubstring() {
        val r = LabelMatcher.pick(listOf(c(1, "Send later"), c(2, "Send"), c(3, "Resend")), "send")
        assertEquals(Pick.One(2, LabelMatcher.Tier.EXACT), r)
    }

    @Test fun shortQueryDoesNotMatchInsideAnotherWord() {
        assertTrue(LabelMatcher.pick(listOf(c(1, "Facebook")), "ok") is Pick.None)
        assertEquals(Pick.One(2, LabelMatcher.Tier.EXACT), LabelMatcher.pick(listOf(c(1, "Facebook"), c(2, "OK")), "ok"))
    }

    @Test fun ambiguousMatchesAreReportedNotGuessed() {
        val r = LabelMatcher.pick(listOf(c(1, "Delete photo"), c(2, "Delete video")), "delete")
        assertTrue(r is Pick.Ambiguous)
    }

    @Test fun arabicIsNormalized() {
        assertEquals(Pick.One(1, LabelMatcher.Tier.EXACT), LabelMatcher.pick(listOf(c(1, "إرسال")), "ارسال"))
    }

    @Test fun appNamesCanPreferTheShortestLabel() {
        val r = LabelMatcher.pick(listOf(c(1, "WhatsApp Business"), c(2, "WhatsApp")), "whatsapp", preferShortestOnTie = true)
        assertEquals(Pick.One(2, LabelMatcher.Tier.EXACT), r)
    }
}
