package com.airi.assistant.execution.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiThoughtSignatureTest {
    @Test
    fun parserKeepsThoughtSignatureOfFunctionCallPart() {
        val event = GeminiSseParser.parse(
            """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"write_file","args":{"path":"a.py"}},"thoughtSignature":"SIG-A"}]},"finishReason":"STOP"}]}"""
        )

        assertEquals(1, event.toolCalls.size)
        assertEquals("write_file", event.toolCalls.single().name)
        assertEquals("SIG-A", event.toolCalls.single().thoughtSignature)
    }

    @Test
    fun parserKeepsFunctionCallThatHasNoArgs() {
        val event = GeminiSseParser.parse(
            """{"candidates":[{"content":{"parts":[{"functionCall":{"name":"current_time"}}]},"finishReason":"STOP"}]}"""
        )

        assertEquals(1, event.toolCalls.size)
        assertEquals("current_time", event.toolCalls.single().name)
        assertEquals("{}", event.toolCalls.single().argumentsJson)
    }

    @Test
    fun parserDoesNotTreatThoughtSummaryAsAnswerText() {
        val event = GeminiSseParser.parse(
            """{"candidates":[{"content":{"parts":[{"text":"hidden reasoning","thought":true},{"text":"answer"}]}}]}"""
        )

        assertEquals("answer", event.text)
    }

    @Test
    fun wireEnvelopeRoundTripPreservesSignature() {
        val wire = NativeToolCallWire.encode(
            NativeToolCallWire.Call("write_file", """{"path":"a.py"}""", thoughtSignature = "SIG-A")
        )

        assertEquals("SIG-A", NativeToolCallWire.decode(wire).single().thoughtSignature)
        assertEquals("SIG-A", ToolCallHistoryCodec.parseMarker(wire)?.thoughtSignature)
    }

    @Test
    fun historyCodecReadsParallelBatchWithSignatureOnFirstCallOnly() {
        val wire = NativeToolCallWire.encode(
            listOf(
                NativeToolCallWire.Call("web_search", """{"q":"paris"}""", id = "1", thoughtSignature = "SIG-A"),
                NativeToolCallWire.Call("web_search", """{"q":"london"}""", id = "2"),
            )
        )

        val calls = ToolCallHistoryCodec.parseMarkers(wire)

        assertEquals(2, calls.size)
        assertEquals("SIG-A", calls[0].thoughtSignature)
        assertEquals("", calls[1].thoughtSignature)
        assertTrue(ToolCallHistoryCodec.parseMarkers("plain text").isEmpty())
    }

    @Test
    fun signatureRequirementFollowsModelGeneration() {
        assertTrue(GeminiAdapter.modelRequiresThoughtSignatures("gemini-3.5-flash-lite"))
        assertTrue(GeminiAdapter.modelRequiresThoughtSignatures("gemini-3-flash-preview"))
        assertFalse(GeminiAdapter.modelRequiresThoughtSignatures("gemini-2.5-flash"))
        assertFalse(GeminiAdapter.modelRequiresThoughtSignatures("models/gemini-2.0-flash"))
    }
}
