package com.airi.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveToolDraftTest {
    private val keys = listOf("content")

    @Test
    fun readsContentFromArgumentsCutAnywhere() {
        val full = """{"filename":"a.py","content":"print(\"hi\")\n\t# \u0645"}"""
        var previous = ""
        for (end in 1..full.length) {
            val value = PartialToolArgs.stringField(full.substring(0, end), keys)?.value ?: continue
            // Never shows something it later takes back.
            assertEquals(true, value.startsWith(previous))
            previous = value
        }
        assertEquals("print(\"hi\")\n\t# م", previous)
    }

    @Test
    fun publishesOnlyFileWritesAndClears() {
        val id = "run-draft"
        LiveToolDraftStore.publish(id, "web_search", """{"content":"x"""", 0L) { it }
        assertNull(LiveToolDraftStore.drafts.value[id])
        LiveToolDraftStore.publish(id, "write_file", """{"filename":"dir/a.py","content":"one\ntwo""", 1_000L) { it }
        val draft = LiveToolDraftStore.drafts.value.getValue(id)
        assertEquals("a.py", draft.fileName)
        assertEquals(2, draft.lines)
        assertEquals(false, draft.complete)
        LiveToolDraftStore.clear(id)
        assertNull(LiveToolDraftStore.drafts.value[id])
    }

    @Test
    fun readsACallTypedAsText() {
        val id = "run-text"
        val reply = """{"tool_call":{"name":"write_file","args":{"filename":"b.md","content":"# T"""
        LiveToolDraftStore.publish(id, null, reply, 0L) { it }
        assertEquals("b.md", LiveToolDraftStore.drafts.value.getValue(id).fileName)
        assertEquals("# T", LiveToolDraftStore.drafts.value.getValue(id).tail)
        LiveToolDraftStore.clear(id)
        LiveToolDraftStore.publish(id, null, """I could use "write_file" with "content": "x" here""", 0L) { it }
        assertNull(LiveToolDraftStore.drafts.value[id])
    }
}
