package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExecutionBudgetFinalDecisionTest {
    @Test
    fun finalReservedDecisionMayReturnItsCompletedResponseAtDecisionCeiling() {
        val budget = ExecutionBudget(
            decisionCycles = 2,
            hardDecisionCycleCeiling = 2,
            toolOperations = 10,
            retries = 10,
            tokens = 100,
        )
        val tracker = ExecutionBudgetTracker(budget, ExecutionClock { 0L })

        assertNull(tracker.beforeDecision())
        assertNull(tracker.beforeDecision())
        assertEquals(BudgetPauseReason.RUN_BUDGET_EXHAUSTED, tracker.recordModelUsage(tokens = 1))

        val finalTracker = ExecutionBudgetTracker(
            budget = budget,
            clock = ExecutionClock { 0L },
            initialUsage = ExecutionUsage(decisionCycles = 2),
        )
        assertNull(finalTracker.recordFinalModelUsage(tokens = 1))
        assertEquals(BudgetPauseReason.RUN_BUDGET_EXHAUSTED, finalTracker.check())
    }

    @Test
    fun finalDecisionStillEnforcesTokenBudget() {
        val tracker = ExecutionBudgetTracker(
            budget = ExecutionBudget(
                decisionCycles = 1,
                hardDecisionCycleCeiling = 1,
                toolOperations = 10,
                retries = 10,
                tokens = 5,
            ),
            clock = ExecutionClock { 0L },
            initialUsage = ExecutionUsage(decisionCycles = 1, tokens = 4),
        )

        assertEquals(BudgetPauseReason.TASK_TOKEN_BUDGET_EXHAUSTED, tracker.recordFinalModelUsage(tokens = 1))
    }
}
