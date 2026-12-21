package com.airi.assistant.attachments

import com.airi.assistant.execution.privacy.PrivacyGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P4 / R-1: redaction must not corrupt JSON or CSV, and the format gate must pass on what is stored. */
class StructuredRedactionTest {
    private fun redact(extension: String, content: String) =
        StructuredRedaction.redact(extension, content) { PrivacyGuard.redactForStorage(it, 100_000) }

    @Test fun compactJsonWithASecretInsideAStringStaysValid() {
        val stored = redact("json", "{\"note\":\"token=abc123\",\"n\":1.5,\"ok\":true}")
        assertFalse(stored.contains("abc123"))
        val result = ArtifactFormatVerifier.verify("a.json", "application/json", stored.toByteArray())
        assertTrue(result.problems.toString(), result.ok)
        assertTrue(stored.contains("1.5"))
    }

    @Test fun nestedArraysAndNumbersSurvive() {
        val stored = redact("json", "{\"a\":[1,2,{\"b\":\"password: hunter2\"}],\"c\":null}")
        assertFalse(stored.contains("hunter2"))
        assertTrue(ArtifactFormatVerifier.verify("a.json", "application/json", stored.toByteArray()).ok)
    }

    @Test fun csvCellsAreRedactedAndRequotedCorrectly() {
        val stored = redact("csv", "name,note\nAIRI,\"line one, token=abc123\nline two\"")
        assertFalse(stored.contains("abc123"))
        assertTrue(ArtifactFormatVerifier.verify("a.csv", "text/csv", stored.toByteArray()).ok)
        assertEquals(2, DelimitedText.parse(stored, ',').rows.size)
    }

    @Test fun otherFormatsAndUnparseableInputAreLeftToTheTextRedactor() {
        assertEquals("# note", redact("md", "# note"))
        assertEquals("{broken", redact("json", "{broken"))
    }
}
