package com.airi.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ResponseLifecycleTest {
    private fun ResponseLifecycle.path(id: String) = history(id).map { it.phase }

    @Test fun toolTurnWalksEveryPhaseOnce() {
        val l = ResponseLifecycle(clock = { 0L })
        l.onTrace("e", ExecutionTraceKind.EXECUTION_STARTED)
        l.onModelRequest("e")
        l.onVisibleOutput("e"); l.onVisibleOutput("e")
        l.onTrace("e", ExecutionTraceKind.TOOL_REQUESTED)
        l.onTrace("e", ExecutionTraceKind.TOOL_STARTED)
        l.onTrace("e", ExecutionTraceKind.NEXT_MODEL_REQUEST)
        l.onTrace("e", ExecutionTraceKind.VERIFICATION_STARTED)
        l.onTrace("e", ExecutionTraceKind.COMPLETED)
        assertEquals(
            listOf(
                ResponsePhase.QUEUED, ResponsePhase.PREPARING, ResponsePhase.MODEL_WAIT, ResponsePhase.STREAMING,
                ResponsePhase.TOOL_PENDING, ResponsePhase.TOOL_RUNNING, ResponsePhase.MODEL_WAIT,
                ResponsePhase.FINALIZING, ResponsePhase.COMPLETED,
            ),
            l.path("e"),
        )
    }

    @Test fun terminalIsFinalAndPartialNeedsOutput() {
        val l = ResponseLifecycle()
        l.onVisibleOutput("a"); l.onTrace("a", ExecutionTraceKind.FAILED)
        l.onTrace("a", ExecutionTraceKind.COMPLETED); l.onVisibleOutput("a")
        assertEquals(ResponsePhase.PARTIAL, l.path("a").last())
        l.onModelRequest("b"); l.onTrace("b", ExecutionTraceKind.FAILED)
        assertEquals(ResponsePhase.FAILED, l.path("b").last())
    }

    @Test fun registryIsBounded() {
        val l = ResponseLifecycle(maxExecutions = 2, maxChanges = 4)
        listOf("a", "b", "c").forEach { l.onModelRequest(it) }
        assertEquals(emptyList<ResponsePhase>(), l.path("a"))
        repeat(10) { l.onVisibleOutput("c"); l.onModelRequest("c") }
        l.onTrace("c", ExecutionTraceKind.CANCELLED)
        assertEquals(ResponsePhase.CANCELLED, l.path("c").last())
        assertEquals(ResponsePhase.QUEUED, l.path("c").first())
    }
}
