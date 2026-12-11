package com.airi.assistant.ui.screens

import com.airi.assistant.ai.agent.trace.AgentStep
import com.airi.assistant.ai.agent.trace.AgentStepType
import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.ai.agent.trace.ModelTurnRecord
import com.airi.assistant.ai.agent.trace.ModelTurnSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRunListInsightsTest {
    private fun turn(n: Int, prompt: Int, output: Int): AgentStep = ModelTurnSteps.toStep(
        ModelTurnRecord(
            turn = n, timestampMs = 1_000L * n, durationMs = 10, providerId = "openai", modelId = "gpt",
            promptTokens = prompt, outputTokens = output, usageSource = "exact_provider",
        ),
    )

    private fun tool(name: String, ok: Boolean = true, err: String? = null) =
        AgentStep(1, AgentStepType.TOOL, name, success = ok, error = err)

    @Test fun tokenTotalsSumModelTurnsOnly() {
        val t = AgentTrace(originalInput = "x", steps = listOf(turn(1, 100, 20), tool("search"), turn(2, 300, 80)))
        val totals = t.tokenTotals()
        assertNotNull(totals)
        assertEquals(400, totals!!.prompt)
        assertEquals(100, totals.output)
        assertEquals(500, totals.total)
    }

    @Test fun tokenTotalsNullWithoutTurnsOrUsage() {
        assertNull(AgentTrace(originalInput = "x", steps = listOf(tool("a"))).tokenTotals())
        assertNull(AgentTrace(originalInput = "x", steps = listOf(turn(1, 0, 0))).tokenTotals())
    }

    @Test fun formatTokenCountIsCompact() {
        assertEquals("0", formatTokenCount(-5))
        assertEquals("950", formatTokenCount(950))
        assertEquals("1k", formatTokenCount(1_000))
        assertEquals("1.2k", formatTokenCount(1_234))
        assertEquals("48k", formatTokenCount(48_000))
        assertEquals("250k", formatTokenCount(250_400))
        assertEquals("1.5M", formatTokenCount(1_500_000))
    }

    @Test fun firstFailedStepSkipsModelTurnsAndSuccesses() {
        val t = AgentTrace(
            originalInput = "x",
            steps = listOf(turn(1, 1, 1), tool("ok"), tool("boom", ok = false, err = "e"), tool("later", ok = false)),
        )
        assertEquals("boom", t.firstFailedStep()?.name)
        assertNull(AgentTrace(originalInput = "x", steps = listOf(tool("ok"))).firstFailedStep())
    }

    @Test fun searchMatchesToolNameAgentAndResolvedModel() {
        val t = AgentTrace(
            originalInput = "hello", agentId = "chat_agent", resolvedModel = "claude-sonnet",
            steps = listOf(tool("write_file")),
        )
        assertTrue(t.matchesQuery("write_file"))
        assertTrue(t.matchesQuery("CHAT_AGENT"))
        assertTrue(t.matchesQuery("sonnet"))
        assertFalse(t.matchesQuery("nothing-here"))
    }

    @Test fun searchMatchesExecutionMessageTaskAndErrorIdentifiers() {
        val t = AgentTrace(
            id = "run-123",
            traceId = "trace-456",
            executionId = "execution-789",
            originalInput = "search trace identifiers",
            messageId = 42L,
            steps = listOf(tool("external_tool").copy(actionId = "action-9")),
            timeline = listOf(
                com.airi.assistant.core.ExecutionTraceEvent(
                    executionId = "execution-789",
                    sequence = 1L,
                    timestampMs = 1L,
                    kind = com.airi.assistant.core.ExecutionTraceKind.TOOL_FAILED,
                    summary = "tool failed",
                    errorCode = "provider_timeout",
                    taskId = "task-321",
                ),
            ),
        )
        assertTrue(t.matchesQuery("run-123"))
        assertTrue(t.matchesQuery("trace-456"))
        assertTrue(t.matchesQuery("execution-789"))
        assertTrue(t.matchesQuery("42"))
        assertTrue(t.matchesQuery("task-321"))
        assertTrue(t.matchesQuery("provider_timeout"))
        assertTrue(t.matchesQuery("action-9"))
    }

    @Test fun countForMatchesFilters() {
        val running = AgentTrace(originalInput = "a", inProgress = true)
        val failed = AgentTrace(originalInput = "b", success = false)
        val done = AgentTrace(originalInput = "c", success = true)
        val all = listOf(running, failed, done)
        assertEquals(3, all.countFor(RunFilter.ALL))
        assertEquals(1, all.countFor(RunFilter.RUNNING))
        assertEquals(1, all.countFor(RunFilter.FAILED))
    }
}

class TraceExportTextTest {
    @Test fun exportSummarisesModelCallsAndHeader() {
        val step = com.airi.assistant.ai.agent.trace.ModelTurnSteps.toStep(
            com.airi.assistant.ai.agent.trace.ModelTurnRecord(
                turn = 1, timestampMs = 1L, durationMs = 5, providerId = "openai", modelId = "gpt",
                promptTokens = 1200, outputTokens = 80, usageSource = "exact_provider",
            ),
        )
        val t = AgentTrace(originalInput = "hello", model = "gpt", provider = "openai", steps = listOf(step))
        val text = t.toClipboardText()
        assertTrue(text.contains("Model call 1 (openai / gpt)"))
        assertTrue(text.contains("1.2k in / 80 out tokens"))
        assertFalse(text.contains("cost_state"))
    }
}
