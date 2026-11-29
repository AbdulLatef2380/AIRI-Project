package com.airi.assistant.ui.text

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamingTextSplitterTest {

    @Test
    fun emptyText() {
        assertEquals(StreamingTextSplitter.Split("", ""), StreamingTextSplitter.split(""))
    }

    @Test
    fun singleGrowingParagraphIsAllTail() {
        val s = StreamingTextSplitter.split("hello wor")
        assertEquals("", s.stable)
        assertEquals("hello wor", s.tail)
    }

    @Test
    fun completedParagraphBecomesStable() {
        val s = StreamingTextSplitter.split("first para\n\nsecond par")
        assertEquals("first para\n\n", s.stable)
        assertEquals("second par", s.tail)
    }

    @Test
    fun openCodeFenceStaysInTailEvenWithBlankLines() {
        val text = "intro\n\n```kotlin\nval a = 1\n\nval b = 2\n"
        val s = StreamingTextSplitter.split(text)
        assertEquals("intro\n\n", s.stable)
        assertEquals("```kotlin\nval a = 1\n\nval b = 2\n", s.tail)
    }

    @Test
    fun closedCodeFenceBecomesStable() {
        val text = "intro\n\n```kotlin\nval a = 1\n```\nafter"
        val s = StreamingTextSplitter.split(text)
        assertEquals("intro\n\n```kotlin\nval a = 1\n```\n", s.stable)
        assertEquals("after", s.tail)
    }

    @Test
    fun stableNeverShrinksAsTextGrows() {
        val full = "ا\n\nب ب\n\n```\nx\n\ny\n```\nجـ\n\nد"
        var previous = ""
        for (i in 1..full.length) {
            val stable = StreamingTextSplitter.split(full.substring(0, i)).stable
            assert(stable.startsWith(previous)) { "stable shrank at $i" }
            previous = stable
        }
        assertEquals(full, StreamingTextSplitter.split(full).let { it.stable + it.tail })
    }
}
