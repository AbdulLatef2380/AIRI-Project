package com.airi.assistant.ui.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongResponseCollapsePolicyTest {
    private fun para(n: Int) = "فقرة رقم $n " + "كلمة ".repeat(40) + "\n\n"

    @Test fun shortTextIsNotCollapsed() {
        val text = "hello\n\nworld"
        assertFalse(LongResponseCollapsePolicy.shouldCollapse(text))
        assertEquals(text, LongResponseCollapsePolicy.collapsedPrefix(text))
    }

    @Test fun longTextIsCutAtParagraphBoundary() {
        val text = (1..400).joinToString("") { para(it) }
        assertTrue(LongResponseCollapsePolicy.shouldCollapse(text))
        val prefix = LongResponseCollapsePolicy.collapsedPrefix(text)
        assertTrue(prefix.length <= LongResponseCollapsePolicy.COLLAPSED_TARGET_CHARS)
        assertTrue(prefix.length > LongResponseCollapsePolicy.COLLAPSED_TARGET_CHARS / 2)
        // Ends on a whole paragraph (the paragraph text ends with "كلمة"), not mid-sentence.
        assertTrue(text.startsWith(prefix))
        assertTrue(prefix.endsWith("كلمة"))
    }

    @Test fun neverEndsInsideAnOpenCodeFence() {
        val code = "```kotlin\n" + "val x = 1\n".repeat(900) + "```\n\n"
        val text = para(1) + para(2) + code + para(3).repeat(200)
        val prefix = LongResponseCollapsePolicy.collapsedPrefix(text)
        val fences = prefix.lines().count { it.trimStart().startsWith("```") }
        assertEquals("fence count must be even", 0, fences % 2)
    }

    @Test fun doesNotSplitSurrogatePair() {
        val text = "a".repeat(LongResponseCollapsePolicy.COLLAPSED_TARGET_CHARS - 1) +
            "😀" + "b".repeat(6000)
        val prefix = LongResponseCollapsePolicy.collapsedPrefix(text)
        assertFalse(prefix.isNotEmpty() && Character.isHighSurrogate(prefix.last()))
    }
}
