package com.airi.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveStepStoreTest {
    @Test
    fun savedDetailsAreRestoredAndDeletedWithClear() {
        val disk = object : LiveStepPersistence {
            var saved = mapOf("run|a" to LiveStepDetail(output = "kept"))
            override fun load() = saved
            override fun save(entries: Map<String, LiveStepDetail>) { saved = entries }
            override fun delete() { saved = emptyMap() }
        }
        LiveStepStore.clear()
        LiveStepStore.attach(disk, java.util.concurrent.Executor { it.run() })
        assertEquals("kept", LiveStepStore.get("run", "a")?.output)
        LiveStepStore.putOutput("run", "b", "new")
        LiveStepStore.flush()
        assertEquals(setOf("run|a", "run|b"), disk.saved.keys)
        LiveStepStore.clear()
        assertEquals(emptyMap<String, LiveStepDetail>(), disk.saved)
    }

    @Test
    fun keepsBoundedDetailsPerAction() {
        LiveStepStore.clear()
        LiveStepStore.putInputs("run", "a", mapOf("query" to "line one\nline two"))
        LiveStepStore.putOutput("run", "a", "x".repeat(LiveStepStore.MAX_OUTPUT_CHARS + 10))
        assertEquals("line one", LiveStepStore.get("run", "a")?.subject())
        assertEquals(LiveStepStore.MAX_OUTPUT_CHARS, LiveStepStore.get("run", "a")?.output?.length)
        repeat(LiveStepStore.MAX_STEPS) { LiveStepStore.putOutput("run", "n$it", "ok") }
        assertEquals(null, LiveStepStore.get("run", "a"))
    }

    @Test
    fun largeOutputsEvictTheOldestByTotalSize() {
        LiveStepStore.clear()
        val output = "x".repeat(LiveStepStore.MAX_OUTPUT_CHARS)
        val fits = LiveStepStore.MAX_TOTAL_CHARS / LiveStepStore.MAX_OUTPUT_CHARS
        repeat(fits + 1) { LiveStepStore.putOutput("run", "n$it", output) }
        assertEquals(null, LiveStepStore.get("run", "n0"))
        assertEquals(output, LiveStepStore.get("run", "n1")?.output)
        LiveStepStore.clear()
    }

    @Test
    fun removingARunDropsOnlyItsDetails() {
        LiveStepStore.clear()
        LiveStepStore.putOutput("gone", "a", "secret")
        LiveStepStore.putOutput("kept", "a", "stays")
        LiveStepStore.remove(setOf("gone"))
        assertEquals(null, LiveStepStore.get("gone", "a"))
        assertEquals("stays", LiveStepStore.get("kept", "a")?.output)
        LiveStepStore.clear()
    }

    @org.junit.Test
    fun narrationGoesToTheNextStepOnly() {
        LiveStepStore.clear()
        LiveStepStore.setNarration("run", "I will search first.")
        LiveStepStore.putInputs("run", "a", mapOf("query" to "x"))
        LiveStepStore.putInputs("run", "b", mapOf("query" to "y"))
        org.junit.Assert.assertEquals("I will search first.", LiveStepStore.get("run", "a")?.narration)
        org.junit.Assert.assertNull(LiveStepStore.get("run", "b")?.narration)
    }

    @org.junit.Test
    fun narrationStopsBeforeTheToolCall() {
        org.junit.Assert.assertEquals("Reading it.", narrationBeforeToolCall("Reading it.\n```json\n{\"tool_call\":{}}"))
        org.junit.Assert.assertEquals("Reading it.", narrationBeforeToolCall("Reading it. {\"tool_call\":{}}"))
        org.junit.Assert.assertEquals("", narrationBeforeToolCall("{\"tool_calls\":[]}"))
    }
}
