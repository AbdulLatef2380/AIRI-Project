package com.airi.assistant.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeneratedArtifactReceiptParserTest {
    private val sha256 = "a".repeat(64)
    private fun output(
        verified: Boolean = true,
        artifactId: String = "a1b2c3d4",
        fileName: String = "airi-report.pdf",
    ) = """{"verified":$verified,"artifactId":"$artifactId","fileName":"$fileName","mimeType":"application/pdf","sha256":"$sha256"}"""

    @Test
    fun acceptsOnlyVerifiedStructuredArtifactToolReceipts() {
        val receipt = GeneratedArtifactReceiptParser.parse("generate_pdf", output())
        assertEquals("a1b2c3d4", receipt?.artifactId)
        assertEquals("airi-report.pdf", receipt?.fileName)
        assertEquals("application/pdf", receipt?.mimeType)
        assertEquals(sha256, receipt?.sha256)
    }

    @Test
    fun rejectsUnverifiedMalformedAndNonArtifactToolResults() {
        assertNull(GeneratedArtifactReceiptParser.parse("generate_pdf", output(verified = false)))
        assertNull(GeneratedArtifactReceiptParser.parse("web_search", output()))
        assertNull(GeneratedArtifactReceiptParser.parse("generate_pdf", "not JSON"))
        assertNull(GeneratedArtifactReceiptParser.parse("generate_pdf", output(artifactId = "../other")))
        assertNull(GeneratedArtifactReceiptParser.parse("generate_pdf", output(fileName = "../report.pdf")))
    }
}
