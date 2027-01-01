package com.airi.assistant.ui.computer

import org.junit.Assert.assertEquals
import org.junit.Test

class ThreadBranchesTest {
    @Test
    fun parallelAgentsDoNotInterleave() {
        val segments = branchSteps(listOf("m1", "a1", "b1", "a2", "m2")) { step ->
            step.take(1).takeIf { it != "m" }
        }
        assertEquals(listOf(null, "a", "b", null), segments.map { it.agent })
        assertEquals(listOf("a1", "a2"), segments[1].steps)
    }
}
