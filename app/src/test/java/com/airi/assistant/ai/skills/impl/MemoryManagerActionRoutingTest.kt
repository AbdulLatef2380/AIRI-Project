package com.airi.assistant.ai.skills.impl

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryManagerActionRoutingTest {
    @Test
    fun namedMemorySaveContentDefaultsToSaveEvenWhenItLooksLikeAUrl() {
        assertEquals(
            "save",
            resolveMemoryAction(
                explicitAction = null,
                content = "https://github.com/owner/repo",
                input = "https://github.com/owner/repo",
            ),
        )
    }

    @Test
    fun explicitActionWinsAndQueryOnlyCallsDefaultToRecall() {
        assertEquals(
            "recall",
            resolveMemoryAction(explicitAction = "RECALL", content = "some text", input = "some text"),
        )
        assertEquals(
            "recall",
            resolveMemoryAction(explicitAction = null, content = null, input = "find what I said earlier"),
        )
    }
}
