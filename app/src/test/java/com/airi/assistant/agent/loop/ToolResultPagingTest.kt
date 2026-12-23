package com.airi.assistant.agent.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolResultPagingTest {
    private val long = "H".repeat(2_600) + "M".repeat(5_000) + "T".repeat(1_150)

    @Test fun shortResultsAreUntouched() {
        assertEquals("ok", ToolResultPaging.bounded("ok", "r1"))
    }

    @Test fun truncationNamesTheExactOmittedRange() {
        val bounded = ToolResultPaging.bounded(long, "r2")
        assertTrue(bounded.length <= ToolResultPaging.CONTEXT_LIMIT)
        assertTrue(bounded.contains("omitted=5000 chars"))
        assertTrue(bounded.contains("ref=r2 offset=2600"))
    }

    @Test fun pagesCoverTheWholeResult() {
        var offset = 0
        val read = StringBuilder()
        while (offset < long.length) {
            val page = ToolResultPaging.page(listOf("x", long), "r2", offset.toString())!!
            assertEquals(1, page.sourceIndex)
            val body = page.text.substringAfter("]\n")
            read.append(body)
            offset += body.length
        }
        assertEquals(long, read.toString())
    }

    @Test fun surrogatePairsAreNotSplit() {
        val text = "a".repeat(ToolResultPaging.PAGE_CHARS - 1) + "😀" + "b"
        val body = ToolResultPaging.page(listOf(text), "r1", null)!!.text.substringAfter("]\n")
        assertEquals(ToolResultPaging.PAGE_CHARS - 1, body.length)
    }

    @Test fun unknownReferenceIsRejected() {
        assertNull(ToolResultPaging.page(listOf("x"), "r9", null))
    }
}
