package com.airi.assistant.ui.screens

import com.airi.assistant.ai.agent.trace.AgentStep
import com.airi.assistant.ai.agent.trace.AgentStepType
import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.ai.agent.trace.CostRecord
import com.airi.assistant.ai.agent.trace.CostState
import com.airi.assistant.ai.agent.trace.ModelTurnRecord
import com.airi.assistant.ai.agent.trace.ModelTurnSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRunCostAndDetailTest {
    private fun turn(n: Int, cost: CostRecord? = null, requested: String = "") = ModelTurnSteps.toStep(
        ModelTurnRecord(
            turn = n, timestampMs = n.toLong(), durationMs = 20, providerId = "openai", modelId = "gpt",
            requestedModelId = requested, promptTokens = 10, outputTokens = 5, usageSource = "exact_provider",
            cost = cost ?: CostRecord.unavailable("cost_not_calculated", "exact_provider"),
        ),
    )

    private fun estimated(amount: String) = CostRecord(
        state = CostState.ESTIMATED, amount = amount, currency = "USD", usageSource = "estimated_local",
        rateSource = "rate-card", rateVersion = "1",
    )

    @Test fun noModelTurnsMeansNoCost() {
        assertNull(AgentTrace(originalInput = "x", steps = listOf(AgentStep(0, AgentStepType.TOOL, "a"))).costTotals())
    }

    @Test fun amountsAreSummedPerCurrencyAndFlaggedEstimated() {
        val totals = AgentTrace(originalInput = "x", steps = listOf(turn(1, estimated("0.001")), turn(2, estimated("0.002")))).costTotals()!!
        assertEquals(mapOf("USD" to "0.003"), totals.amounts)
        assertTrue(totals.estimated)
        assertFalse(totals.partial)
    }

    @Test fun unavailableTurnMakesTotalPartialNeverZero() {
        val totals = AgentTrace(originalInput = "x", steps = listOf(turn(1, estimated("0.001")), turn(2))).costTotals()!!
        assertTrue(totals.partial)
        assertEquals(1, totals.unavailableTurns)
        val none = AgentTrace(originalInput = "x", steps = listOf(turn(1))).costTotals()!!
        assertFalse(none.hasAmount)
    }

    @Test fun modelCallDetailIsReadableAndShowsSwitch() {
        val text = turn(2, estimated("0.001"), requested = "gpt-big").toDetailText()
        assertTrue(text.startsWith("Model call 2 (openai / gpt)"))
        assertTrue(text.contains("requested: gpt-big"))
        assertTrue(text.contains("tokens: 10 in / 5 out"))
        assertTrue(text.contains("cost: 0.001 USD (estimated)"))
    }

    @Test fun toolStepDetailKeepsRawDump() {
        val step = AgentStep(0, AgentStepType.TOOL, "write_file", inputParams = mapOf("path" to "a.txt"), outputSummary = "ok", durationMs = 12)
        val text = step.toDetailText()
        assertTrue(text.contains("Write File (Tool)"))
        assertTrue(text.contains("path: a.txt"))
        assertTrue(text.endsWith("ok"))
    }
}
