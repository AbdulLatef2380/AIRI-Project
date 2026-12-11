package com.airi.assistant.ai.agent.trace

import org.junit.Assert.assertEquals
import org.junit.Test

class CostRecordTest {
    @Test fun unknownRateNeverBecomesZeroCost() {
        val cost = CostRecord.estimate(1_000, 500, "exact_provider", null)
        assertEquals(CostState.UNAVAILABLE, cost.state)
        assertEquals("rate_unavailable", cost.reasonCode)
        assertEquals(null, cost.amount)
    }

    @Test fun knownRateProducesAnEstimateNotABill() {
        val rate = ModelCostRate("p", "m", "USD", "2.00", "10.00", "provider-rate-card", "2026-01")
        val cost = CostRecord.estimate(1_000_000, 500_000, "exact_provider", rate)
        assertEquals(CostState.ESTIMATED, cost.state)
        assertEquals("7", cost.amount)
        assertEquals("USD", cost.currency)
        assertEquals("provider-rate-card", cost.rateSource)
        assertEquals("2026-01", cost.rateVersion)
    }

    @Test fun missingUsageIsUnavailableEvenWhenRateExists() {
        val rate = ModelCostRate("p", "m", "USD", "2", "10", "source", "v1")
        val cost = CostRecord.estimate(null, 1, "unavailable", rate)
        assertEquals(CostState.UNAVAILABLE, cost.state)
        assertEquals("usage_unavailable", cost.reasonCode)
        assertEquals(null, cost.amount)
    }

    @Test fun aggregateSeparatesEstimatedFromBilledAndReportsUnavailableTurns() {
        val rate = ModelCostRate("p", "m", "USD", "2", "10", "source", "v1")
        val estimated = CostRecord.estimate(1_000_000, 0, "exact_provider", rate)
        val turns = listOf(
            ModelTurnRecord(1, 1L, 1L, "p", "m", promptTokens = 1_000_000, outputTokens = 0, usageSource = "exact_provider", cost = estimated),
            ModelTurnRecord(2, 2L, 1L, "p", "m", cost = CostRecord.unavailable("rate_unavailable")),
        )
        val total = aggregateExecutionCosts(turns)
        assertEquals(mapOf("USD" to "2"), total.estimatedByCurrency)
        assertEquals(emptyMap<String, String>(), total.billedByCurrency)
        assertEquals(1, total.unavailableTurns)
        assertEquals(true, total.costUnavailable)
    }

    @Test fun costAndRateProvenanceSurviveModelTurnStepRoundTrip() {
        val rate = ModelCostRate("provider-x", "model-y", "USD", "1", "2", "provider-rate-card", "v7")
        val cost = CostRecord.estimate(1_000_000, 500_000, "exact_provider", rate)
        val record = ModelTurnRecord(
            turn = 1, timestampMs = 10L, durationMs = 5L,
            providerId = rate.providerId, modelId = rate.modelId,
            promptTokens = 1_000_000, outputTokens = 500_000,
            usageSource = "exact_provider", cost = cost,
        )
        val decoded = ModelTurnSteps.view(ModelTurnSteps.toStep(record))?.cost
        assertEquals(CostState.ESTIMATED, decoded?.state)
        assertEquals(cost.amount, decoded?.amount)
        assertEquals("USD", decoded?.currency)
        assertEquals("provider-rate-card", decoded?.rateSource)
        assertEquals("v7", decoded?.rateVersion)
        assertEquals("exact_provider", decoded?.usageSource)
    }

    @Test fun modelTurnIdentityAndRuntimeEvidenceSurviveStepRoundTrip() {
        val record = ModelTurnRecord(
            turn = 2,
            timestampMs = 200L,
            durationMs = 40L,
            providerId = "cloud-provider",
            modelId = "cloud-model",
            modelTurnId = "execution-1:2",
            taskId = "task-1",
            taskRunId = "run-1",
            stepId = "model-turn-2",
            runtimeType = "CLOUD",
            requestStartedAtMs = 160L,
            responseStartedAtMs = 190L,
            completedAtMs = 200L,
            attempt = 2,
            errorCode = "CONNECTION_LOST",
        )

        val decoded = ModelTurnSteps.view(ModelTurnSteps.toStep(record))

        assertEquals("execution-1:2", decoded?.modelTurnId)
        assertEquals("task-1", decoded?.taskId)
        assertEquals("run-1", decoded?.taskRunId)
        assertEquals("model-turn-2", decoded?.stepId)
        assertEquals("CLOUD", decoded?.runtimeType)
        assertEquals(160L, decoded?.requestStartedAtMs)
        assertEquals(190L, decoded?.responseStartedAtMs)
        assertEquals(200L, decoded?.completedAtMs)
        assertEquals(2, decoded?.attempt)
        assertEquals("CONNECTION_LOST", decoded?.errorCode)
    }
}
