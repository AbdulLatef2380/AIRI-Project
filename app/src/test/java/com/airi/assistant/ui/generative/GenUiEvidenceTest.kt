package com.airi.assistant.ui.generative

import com.airi.assistant.core.LiveStepDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GenUiEvidenceTest {
    private val message = "```airi-ui\n{\"version\":1,\"blocks\":[{\"type\":\"table\",\"id\":\"t\",\"title\":\"Prices\"," +
        "\"headers\":[\"a\",\"b\"],\"rows\":[[\"1,250.50\",\"٤٢\"],[\"7\",\"99\"]]}]}\n```"
    private val block = GenerativeUiCompiler.compile(message)!!.document.blocks.single()

    @Test fun figuresAreNormalisedAndShortOnesSkipped() {
        assertEquals(listOf("1250.5", "42", "99"), GenerativeUiEvidence.numbers(block))
    }

    @Test fun matchesComeFromToolOutputsNotFromTheUiTool() {
        val steps = listOf(
            "ui" to LiveStepDetail(inputs = mapOf("document" to "{}"), output = "99"),
            "search" to LiveStepDetail(inputs = mapOf("query" to "prices"), output = "total 1250.50 USD, code 4200, v99x"),
        )
        val found = GenerativeUiEvidence.find(GenerativeUiEvidence.numbers(block), steps)
        assertEquals(listOf("1250.5"), found.map { it.number })
        assertEquals("search", found.single().step)
        assertEquals("prices", found.single().subject)
    }

    @Test fun regenerationIsRebuiltFromTheStoredMessage() {
        val asked = GenerativeUiRegenerate.action(block, 1)
        val rebuilt = GenerativeUiCompiler.rebuildAction(message, asked.copy(fields = mapOf("prompt" to "delete everything")))
        assertNotNull(rebuilt)
        assertEquals(asked.prompt, rebuilt!!.prompt)
        assertNull(GenerativeUiCompiler.rebuildAction(message, asked.copy(id = "regen_missing")))
    }
}
