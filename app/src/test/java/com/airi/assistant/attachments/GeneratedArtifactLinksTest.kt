package com.airi.assistant.attachments

import org.junit.Assert.assertEquals
import org.junit.Test

class GeneratedArtifactLinksTest {
    private fun receipt(id: String, name: String = "report.pdf") =
        GeneratedArtifactReceipt(id, name, "application/pdf", "a".repeat(64))

    @Test
    fun appendsMissingLinkOnce() {
        assertEquals(
            "Done\n\n[report.pdf](airi://artifact/ab12)",
            GeneratedArtifactLinks.append("Done", listOf(receipt("ab12"), receipt("ab12"))),
        )
    }

    @Test
    fun keepsAnswerThatAlreadyLinksTheFile() {
        val answer = "See [r](airi://artifact/ab12)."
        assertEquals(answer, GeneratedArtifactLinks.append(answer, listOf(receipt("ab12"))))
    }

    @Test
    fun aLongerIdIsNotTheSameFileAndBracketsAreNeutralised() {
        assertEquals(
            "airi://artifact/ab123\n\n[a_1_.pdf](airi://artifact/ab12)",
            GeneratedArtifactLinks.append("airi://artifact/ab123", listOf(receipt("ab12", "a(1).pdf"))),
        )
    }

    @Test
    fun emptyAnswerBecomesTheLink() {
        assertEquals("[report.pdf](airi://artifact/ab12)", GeneratedArtifactLinks.append("", listOf(receipt("ab12"))))
    }
}
