package com.airi.assistant.data.run

import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CanonicalRunOverlayTest {
    private val live = AgentTrace(
        id = "trace-e", originalInput = "x", executionId = "e", inProgress = true,
        timeline = listOf(ExecutionTraceEvent(eventId = "1", executionId = "e", sequence = 1, timestampMs = 1,
            kind = ExecutionTraceKind.EXECUTION_STARTED, summary = "s", taskId = "t")),
    )
    private fun row(status: String, task: String = "t") = AgentRunEntity(
        id = "canonical:$task:r", title = "x", status = status, startedAtMs = 1, endedAtMs = 2,
        executionId = "e", sessionId = "", messageId = null, canonicalTaskId = task,
    )

    @Test fun storedOutcomeClosesAStaleLiveRun() {
        val merged = CanonicalRunOverlay.apply(listOf(live), listOf(row("FAILED"))).single()
        assertFalse(merged.inProgress)
        assertEquals("FAILED", merged.terminalKind)
        assertFalse(merged.success)
    }

    @Test fun runningRowsAndOtherTasksChangeNothing() {
        assertEquals(listOf(live), CanonicalRunOverlay.apply(listOf(live), listOf(row("RUNNING"), row("FAILED", "child"))))
    }
}
