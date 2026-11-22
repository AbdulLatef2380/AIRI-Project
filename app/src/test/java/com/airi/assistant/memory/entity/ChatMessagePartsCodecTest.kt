package com.airi.assistant.memory.entity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ChatMessagePartsCodecTest {
    @Test
    fun roundTripsAllSupportedTypesAndOrdersByStableOrdinal() {
        val parts = listOf(
            FinalMessagePart("final", 7, "Final answer", verified = true),
            TextMessagePart("text", 0, "Visible context"),
            TraceMessagePart("trace", 1, "exec-1", "Trace available", "task-1", "run-1"),
            ToolMessagePart("tool", 2, "search", 4, outputAvailable = true),
            ApprovalMessagePart("approval", 3, "approval-1", "pending", "Confirm action"),
            ArtifactMessagePart("artifact", 4, "artifact-1", "report.md", "text/markdown", "sha256"),
            GenUiMessagePart("genui", 5, 1, "message-1", "task-1", "run-1", "document-1"),
            ErrorMessagePart("error", 6, "NETWORK", "Connection unavailable", retryable = true, needsUserAction = false),
        )

        val decoded = ChatMessagePartsCodec.decode(ChatMessagePartsCodec.encode(parts))

        assertEquals(parts.sortedBy { it.order }, decoded)
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7), decoded.map { it.order })
    }

    @Test
    fun legacyAndMalformedRowsBecomeAPlainTextPart() {
        val legacyText = "A preserved legacy response"
        val expected = listOf(TextMessagePart("legacy-row-42", 0, legacyText))

        assertEquals(expected, ChatMessagePartsCodec.decodeOrLegacy(null, legacyText, "legacy-row-42"))
        assertEquals(expected, ChatMessagePartsCodec.decodeOrLegacy("", legacyText, "legacy-row-42"))
        assertEquals(expected, ChatMessagePartsCodec.decodeOrLegacy("not-json", legacyText, "legacy-row-42"))
        assertEquals(
            expected,
            ChatMessagePartsCodec.decodeOrLegacy("""{"schemaVersion":999,"parts":[]}""", legacyText, "legacy-row-42"),
        )
        assertEquals(
            expected,
            ChatMessagePartsCodec.decodeOrLegacy(
                """{"schemaVersion":1,"parts":[{"id":"x","order":0,"type":"future-part"}]}""",
                legacyText,
                "legacy-row-42",
            ),
        )
    }

    @Test
    fun rendererProjectionNeverChangesTheLegacyTextContract() {
        val legacyText = "The exact answer users already copy and share"
        val matchingTypedParts = listOf(
            TraceMessagePart("trace", 0, "exec", "Trace available"),
            FinalMessagePart("final", 1, legacyText),
            ToolMessagePart("tool", 2, "search", 1),
        )
        val mismatchedTypedParts = listOf(FinalMessagePart("final", 0, "different text"))

        assertEquals(legacyText, ChatMessagePartsCodec.textForRenderer(matchingTypedParts, legacyText))
        assertEquals(legacyText, ChatMessagePartsCodec.textForRenderer(mismatchedTypedParts, legacyText))
        assertEquals(legacyText, ChatMessagePartsCodec.textForRenderer(emptyList(), legacyText))
        assertNotEquals("different text", ChatMessagePartsCodec.textForRenderer(mismatchedTypedParts, legacyText))
    }

    @Test
    fun duplicatePartIdsOrOrderAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatMessagePartsCodec.encode(
                listOf(TextMessagePart("duplicate", 0, "a"), FinalMessagePart("duplicate", 1, "b")),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ChatMessagePartsCodec.encode(
                listOf(TextMessagePart("a", 0, "a"), FinalMessagePart("b", 0, "b")),
            )
        }
    }
}
