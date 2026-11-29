package com.airi.assistant.ai.remote

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteJsonTest {

    @Test
    fun deltaDecodesUnicodeEscapesToArabic() {
        val payload = """{"choices":[{"delta":{"content":"\u0645\u0631\u062d\u0628\u0627"}}]}"""
        assertEquals("مرحبا", RemoteJson.parseDeltaText(payload))
    }

    @Test
    fun deltaDecodesSurrogatePairEmoji() {
        val payload = """{"choices":[{"delta":{"content":"\ud83d\ude00"}}]}"""
        assertEquals("😀", RemoteJson.parseDeltaText(payload))
    }

    @Test
    fun deltaKeepsEscapedBackslashFollowedByN() {
        // JSON text  a\\nb  is: a, backslash, n, b  (NOT a newline).
        val payload = """{"choices":[{"delta":{"content":"a\\nb"}}]}"""
        assertEquals("a\\nb", RemoteJson.parseDeltaText(payload))
    }

    @Test
    fun deltaWithNullOrMissingContentIsEmpty() {
        assertEquals("", RemoteJson.parseDeltaText("""{"choices":[{"delta":{"role":"assistant","content":null}}]}"""))
        assertEquals("", RemoteJson.parseDeltaText("""{"choices":[{"delta":{}}]}"""))
        assertEquals("", RemoteJson.parseDeltaText("not json"))
    }

    @Test
    fun completionDecodesUnicodeAndTrims() {
        val body = """{"choices":[{"message":{"role":"assistant","content":" \u0627\u0644\u0639\u0631\u0628\u064a\u0629\n"}}]}"""
        assertEquals("العربية", RemoteJson.parseCompletionText(body))
    }

    @Test
    fun completionFallsBackToRawBodyWhenNotACompletion() {
        assertEquals("oops", RemoteJson.parseCompletionText("oops"))
    }

    @Test
    fun requestEscapesTabCarriageReturnQuotesAndArabic() {
        val prompt = "def f():\n\treturn \"x\"\r\n// مرحبا \\ end"
        val json = RemoteJson.buildChatRequest("m", "sys\tprompt", prompt, 512, 0.8f, stream = true)
        val parsed = JSONObject(json) // must be valid JSON
        val messages = parsed.getJSONArray("messages")
        assertEquals("sys\tprompt", messages.getJSONObject(0).getString("content"))
        assertEquals(prompt, messages.getJSONObject(1).getString("content"))
        assertTrue(parsed.getBoolean("stream"))
        assertEquals(0.8, parsed.getDouble("temperature"), 1e-9)
        assertEquals(512, parsed.getInt("max_tokens"))
    }

    @Test
    fun blankSystemPromptIsOmitted() {
        val json = RemoteJson.buildChatRequest("m", "  ", "hi", 16, 0.5f, stream = false)
        assertEquals(1, JSONObject(json).getJSONArray("messages").length())
    }
}
