package com.airi.assistant.ui.run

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

class RunModelCostItemTest {
    private fun item(cost: CostRecord): ModelRunItem.TurnDetail {
        val step = ModelTurnSteps.toStep(
            ModelTurnRecord(
                turn = 1, timestampMs = 5L, durationMs = 10, providerId = "openai", modelId = "gpt",
                promptTokens = 3, outputTokens = 2, usageSource = "estimated_local", cost = cost,
            ),
        )
        return buildModelItems(AgentTrace(originalInput = "x", steps = listOf(step))).filterIsInstance<ModelRunItem.TurnDetail>().single()
    }

    @Test fun estimatedCostIsCarriedWithItsFlag() {
        val cost = CostRecord(CostState.ESTIMATED, "0.0012", "USD", "estimated_local", "rate-card", "1")
        val turn = item(cost)
        assertEquals("USD 0.0012", turn.costAmount)
        assertTrue(turn.costEstimated)
    }

    @Test fun unavailableCostIsNullNotZero() {
        val turn = item(CostRecord.unavailable("rate_unavailable", "estimated_local"))
        assertNull(turn.costAmount)
        assertFalse(turn.costEstimated)
    }
}
