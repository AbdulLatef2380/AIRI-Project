package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class P0C5C7ContractTest {
    private fun runningTask(): DurableTask = DurableTask(
        id = "chat-task",
        title = "Chat mission",
        description = "contract",
        agentId = "agent_loop",
        input = "continue",
        plan = listOf(TaskPlanStep(id = "step-1", title = "AgentLoop")),
    ).beginRun("run-1", "step-1", nowMs = 100L).updateStep(
        "step-1",
        checkpointData = DurableExecutionCheckpointCodec.encode(DurableExecutionCheckpoint(1, "step-1", true, "checkpoint-1")),
        nowMs = 150L,
    )

    @Test
    fun userStopIsResumableAndRetainsCheckpoint() {
        val paused = runningTask().pauseForUser("stop button", nowMs = 200L)!!
        assertEquals(DurableTaskStatus.PAUSED, paused.status)
        assertEquals(TaskPauseReason.USER, paused.pauseReason)
        assertEquals("checkpoint-1", DurableExecutionCheckpointCodec.decode(paused.checkpointData)?.continuationData)
        assertFalse(paused.isTerminal)
        assertEquals(TaskRunStatus.PAUSED, paused.runs.single().status)
    }

    @Test
    fun userStopIsIdempotentAndTerminalCancelRemainsTerminal() {
        val paused = runningTask().pauseForUser(nowMs = 200L)!!
        assertNull(paused.pauseForUser(nowMs = 300L))
        val cancelled = runningTask().cancel(nowMs = 200L)
        assertEquals(DurableTaskStatus.CANCELLED, cancelled.status)
        assertTrue(cancelled.isTerminal)
        assertTrue(runCatching { cancelled.resume("run-2", nowMs = 300L) }.isFailure)
    }

    @Test
    fun resumeKeepsTaskIdentityAndCreatesFreshRun() {
        val paused = runningTask().pauseForUser(nowMs = 200L)!!
        val resumed = paused.resume("run-2", "continue safely", nowMs = 300L)
        assertEquals("chat-task", resumed.id)
        assertEquals("run-2", resumed.currentRunId)
        assertNotEquals("run-1", resumed.currentRunId)
        assertEquals("checkpoint-1", DurableExecutionCheckpointCodec.decode(resumed.checkpointData)?.continuationData)
    }

    @Test
    fun toolBudgetIsIndependentFromDecisionBudgetAndModelUsageIsCumulative() {
        var now = 0L
        val tracker = ExecutionBudgetTracker(
            ExecutionBudget(decisionCycles = 200, toolOperations = 2, tokens = 10, runDeadlineMs = 1000L),
            ExecutionClock { now },
        )
        assertNull(tracker.beforeDecision())
        assertNull(tracker.beforeTool())
        assertNull(tracker.recordModelUsage(5))
        assertEquals(5L, tracker.usage.tokens)
        assertNull(tracker.beforeTool())
        assertEquals(BudgetPauseReason.TOOL_OPERATION_BUDGET_EXHAUSTED, tracker.beforeTool())
        assertEquals(BudgetPauseReason.TOOL_OPERATION_BUDGET_EXHAUSTED, tracker.recordModelUsage(5))
        now = 1000L
        assertEquals(BudgetPauseReason.RUN_BUDGET_EXHAUSTED, tracker.check())
    }

    @Test
    fun loopGuardReportsIndependentRepeatedAndStagnantSignals() {
        val guard = ExecutionLoopGuard(maxIdenticalCalls = 2, maxNoProgressTurns = 3)
        assertTrue(guard.observeCall("read:a"))
        assertTrue(guard.observeCall("read:a"))
        assertFalse(guard.observeCall("read:a"))
        assertTrue(guard.observeTurn("turn-1"))
        assertTrue(guard.observeTurn("turn-1"))
        assertTrue(guard.observeTurn("turn-1"))
        assertFalse(guard.observeTurn("turn-1"))
    }
}
