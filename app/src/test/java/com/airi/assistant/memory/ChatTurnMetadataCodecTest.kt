package com.airi.assistant.memory

import com.airi.assistant.memory.entity.ChatTurnMetadata
import com.airi.assistant.memory.entity.ChatTurnMetadataCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTurnMetadataCodecTest {
    @Test
    fun roundTripPreservesDurableExecutionEvidenceWithoutContent() {
        val encoded = ChatTurnMetadataCodec.encode(
            ChatTurnMetadata(
                sessionId = "session-1",
                taskId = "task-1",
                runId = "run-1",
                executionId = "exec-1",
                requestedProvider = "google",
                requestedModel = "gemini",
                resolvedProvider = "local",
                resolvedModel = "llama",
                fallbackReason = "credential unavailable",
                ragSource = "chronological_fallback",
                ragFallback = true,
                ragResultCount = 2,
                ragChars = 480,
                summaryCoverageThrough = 12,
                privacyLevel = 1,
            )
        )

        val decoded = ChatTurnMetadataCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals("session-1", decoded?.sessionId)
        assertEquals("task-1", decoded?.taskId)
        assertEquals("run-1", decoded?.runId)
        assertEquals("exec-1", decoded?.executionId)
        assertEquals("google", decoded?.requestedProvider)
        assertEquals("local", decoded?.resolvedProvider)
        assertEquals("chronological_fallback", decoded?.ragSource)
        assertTrue(decoded?.ragFallback == true)
        assertEquals(12, decoded?.summaryCoverageThrough)
        assertFalse(encoded.contains("private prompt"))
    }

    @Test
    fun codecBoundsIdentifiersAndRejectsUnknownSchema() {
        val encoded = ChatTurnMetadataCodec.encode(
            ChatTurnMetadata(
                sessionId = "s".repeat(500),
                taskId = "t".repeat(500),
                runId = "r".repeat(500),
                executionId = "x".repeat(500),
                fallbackReason = "r".repeat(500),
                ragChars = -1,
                privacyLevel = 99,
            )
        )
        val decoded = ChatTurnMetadataCodec.decode(encoded)
        assertEquals(120, decoded?.sessionId?.length)
        assertEquals(120, decoded?.taskId?.length)
        assertEquals(120, decoded?.runId?.length)
        assertEquals(120, decoded?.executionId?.length)
        assertEquals(160, decoded?.fallbackReason?.length)
        assertEquals(0, decoded?.ragChars)
        assertEquals(3, decoded?.privacyLevel)
        assertNull(ChatTurnMetadataCodec.decode("{\"schemaVersion\":99}"))
    }

    @Test
    fun codecReadsSchemaV1WithoutNewExecutionScopeIdentifiers() {
        val decoded = ChatTurnMetadataCodec.decode(
            """{"schemaVersion":1,"executionId":"legacy-exec","ragSource":"none"}"""
        )

        assertNotNull(decoded)
        assertEquals(1, decoded?.schemaVersion)
        assertEquals("legacy-exec", decoded?.executionId)
        assertNull(decoded?.sessionId)
        assertNull(decoded?.taskId)
        assertNull(decoded?.runId)
    }
}
