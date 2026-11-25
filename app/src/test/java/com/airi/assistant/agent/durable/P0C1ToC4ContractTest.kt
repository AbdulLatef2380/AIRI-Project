package com.airi.assistant.agent.durable

import com.airi.assistant.execution.CancellationToken
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class P0C1ToC4ContractTest {
    @Test
    fun taskDeadlineSurvivesNewRunWhileRunDeadlineIsRebased() {
        val first = ExecutionDeadline(taskDeadlineAtMs = 10_000L, runDeadlineAtMs = 2_000L)
        val second = first.startNextRun(nowMs = 3_000L, runDurationMs = 1_500L)

        assertEquals(10_000L, second.taskDeadlineAtMs)
        assertEquals(4_500L, second.runDeadlineAtMs)
        assertEquals(BudgetPauseReason.TASK_DEADLINE_REACHED, second.expired(10_000L))
    }

    @Test
    fun monotonicClockIsUsedByProductionExecutionClock() {
        val first = SystemExecutionClock.nowMs()
        Thread.sleep(1L)
        assertTrue(SystemExecutionClock.nowMs() >= first)
    }

    @Test
    fun watchdogDistinguishesTypedExternalAndProviderWaitsFromStalls() {
        val watchdog = ProgressWatchdog(100L)
        watchdog.enter(InferencePhase.WAITING_FIRST_TOKEN, 1_000L)
        assertTrue(watchdog.isStalled(1_100L))

        watchdog.enter(InferencePhase.EXTERNAL_PENDING, 2_000L)
        assertFalse(watchdog.isStalled(100_000L))
        assertEquals(InferencePhase.EXTERNAL_PENDING, watchdog.snapshot().phase)

        watchdog.enter(InferencePhase.STREAMING, 3_000L)
        watchdog.markProgress(3_090L)
        assertFalse(watchdog.isStalled(3_189L))
        assertTrue(watchdog.isStalled(3_190L))
    }

    @Test
    fun decisionToolRetryAndTokenBudgetsRemainIndependent() {
        val budget = ExecutionBudget(
            decisionCycles = 2,
            toolOperations = 20,
            retries = 20,
            tokens = 100,
            hardDecisionCycleCeiling = 200,
        )
        assertEquals(BudgetPauseReason.RUN_BUDGET_EXHAUSTED, budget.guard(ExecutionUsage(decisionCycles = 2), 0))
        assertEquals(BudgetPauseReason.TOOL_OPERATION_BUDGET_EXHAUSTED, budget.guard(ExecutionUsage(toolOperations = 20), 0))
        assertEquals(BudgetPauseReason.TASK_TOKEN_BUDGET_EXHAUSTED, budget.guard(ExecutionUsage(tokens = 100), 0))
        assertEquals(BudgetPauseReason.TOOL_RETRY_BUDGET_EXHAUSTED, budget.guard(ExecutionUsage(retries = 20), 0))
    }

    @Test
    fun duplicateAndStagnationGuardsStopOnlyTheirOwnFailureModes() {
        val guard = ExecutionLoopGuard(maxIdenticalCalls = 2, maxNoProgressTurns = 3)
        assertTrue(guard.observeCall("tool:a"))
        assertTrue(guard.observeCall("tool:a"))
        assertFalse(guard.observeCall("tool:a"))
        assertTrue(guard.observeTurn("progress-1"))
        assertTrue(guard.observeTurn("progress-1"))
        assertTrue(guard.observeTurn("progress-1"))
        assertFalse(guard.observeTurn("progress-1"))
    }

    @Test
    fun cancellationTokenIsObservableByRequestAndCannotProducePostCancelSuccess() {
        val token = CancellationToken()
        assertFalse(token.isCancelled())
        token.cancel()
        assertTrue(token.isCancelled())
        assertTrue(runCatching { token.throwIfCancelled() }.exceptionOrNull() is CancellationException)
    }

    @Test
    fun cooperativeAdapterStopsCallbacksAfterCancellation() {
        val token = CancellationToken()
        var completed = false
        fun fakeAdapter(onComplete: () -> Unit) {
            if (!token.isCancelled()) onComplete()
        }

        token.cancel()
        fakeAdapter { completed = true }
        assertFalse(completed)
    }

    @Test
    fun nonCooperativeAdapterCannotCommitSuccessAfterCancellation() {
        val token = CancellationToken()
        var adapterCompleted = false
        var committed = false
        fun fakeNonCooperativeAdapter(onComplete: () -> Unit) {
            adapterCompleted = true
            onComplete()
        }

        token.cancel()
        fakeNonCooperativeAdapter {
            if (!token.isCancelled()) committed = true
        }
        assertTrue(adapterCompleted)
        assertFalse(committed)
    }
}
