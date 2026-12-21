package com.airi.assistant.ai.agent.trace

import com.airi.assistant.core.ExecutionStatusBus
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.isExecutionTerminal
import com.airi.assistant.data.run.AgentRunMapper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for the Agent Trace audit fixes (sticky failures, recovery, cycles, model ids). */
class TraceAuditFixesTest {
    @After
    fun tearDown() {
        ExecutionStatusBus.reset()
    }

    private fun map(vararg events: ExecutionTraceEvent, model: String? = null) = requireNotNull(
        ChatExecutionTraceMapper.toAgentTrace("e", "s", 1L, "q", events.toList(), "answer", model = model)
    )

    private fun event(seq: Long, kind: ExecutionTraceKind, actionId: String? = null, errorCode: String? = null) =
        ExecutionTraceEvent("e", seq, 1_000L + seq, kind, summary = "s", actionId = actionId, errorCode = errorCode)

    @Test
    fun lateResultReturnedNeverTurnsAFailedToolGreen() {
        val trace = map(
            event(1, ExecutionTraceKind.TOOL_REQUESTED, "a"),
            event(2, ExecutionTraceKind.TOOL_FAILED, "a", errorCode = "tool_error"),
            event(3, ExecutionTraceKind.RESULT_RETURNED, "a"),
            event(4, ExecutionTraceKind.COMPLETED),
        )
        val step = trace.steps.first { it.actionId == "a" }
        assertFalse(step.success)
        assertEquals("tool_error", step.errorCode)
        assertTrue(step.error.orEmpty().startsWith("Error omitted"))
    }

    @Test
    fun oneRecoveringMarkerCoversTwoConsecutiveFailures() {
        val trace = map(
            event(1, ExecutionTraceKind.TOOL_FAILED, "a"),
            event(2, ExecutionTraceKind.TOOL_FAILED, "b"),
            event(3, ExecutionTraceKind.RECOVERING),
            event(4, ExecutionTraceKind.TOOL_COMPLETED, "c"),
            event(5, ExecutionTraceKind.COMPLETED),
        )
        assertTrue(trace.success)
    }

    @Test
    fun terminalKindIsRecordedAndApprovalCancelIsTerminal() {
        assertTrue(ExecutionTraceKind.APPROVAL_CANCELLED.isExecutionTerminal)
        val trace = map(event(1, ExecutionTraceKind.TOOL_REQUESTED, "a"), event(2, ExecutionTraceKind.APPROVAL_CANCELLED))
        assertEquals("APPROVAL_CANCELLED", trace.terminalKind)
        assertFalse(trace.inProgress)
        assertTrue(AgentRunMapper.isCancelled(trace))
    }

    @Test
    fun vendorSlashModelIdsSurviveTheMapper() {
        val trace = map(event(1, ExecutionTraceKind.COMPLETED), model = "anthropic/claude-x")
        assertEquals("anthropic/claude-x", trace.model)
        val hostile = map(event(1, ExecutionTraceKind.COMPLETED), model = "../etc/passwd")
        assertEquals("unknown", hostile.model)
    }

    @Test
    fun hierarchyWithSelfParentAndCyclesKeepsEveryNodeReachable() {
        fun step(id: String, parent: String?) = AgentStep(
            stepIndex = 0, type = AgentStepType.TASK_STEP, name = id, success = true,
            timestampMs = 1L, actionId = id, parentId = parent, eventId = id,
        )
        val trace = AgentTrace(
            id = "t", originalInput = "", finalResult = "", success = true, timestamp = 1L,
            steps = listOf(step("self", "self"), step("x", "y"), step("y", "x")),
        )
        val all = ArrayDeque<AgentTraceNode>(trace.hierarchy)
        val seen = mutableSetOf<String>()
        while (all.isNotEmpty()) {
            val node = all.removeFirst()
            if (seen.add(node.step.name)) all.addAll(node.children)
        }
        assertEquals(setOf("self", "x", "y"), seen)
    }

    @Test
    fun nextModelRequestAfterAFailedToolEmitsRecovering() {
        val id = "exec-recover"
        ExecutionStatusBus.onGraphStarted("goal", 1, id, "session-1")
        ExecutionStatusBus.onToolRequested(id, "act-1", "some_tool")
        ExecutionStatusBus.onToolStarted(id, "act-1", "some_tool")
        ExecutionStatusBus.onToolFailed(id, "act-1", "some_tool", 5L, errorCode = "tool_error")
        ExecutionStatusBus.onNextModelRequest(id)
        ExecutionStatusBus.onNextModelRequest(id)
        val recovering = ExecutionStatusBus.traceSnapshot(id).filter { it.kind == ExecutionTraceKind.RECOVERING }
        assertEquals(1, recovering.size)
        assertNotNull(recovering.single().actionId)
    }
}
