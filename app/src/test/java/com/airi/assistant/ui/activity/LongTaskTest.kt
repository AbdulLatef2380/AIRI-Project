package com.airi.assistant.ui.activity

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongTaskTest {
    private fun step(kind: StepKind, state: StepState, durationMs: Long? = null) =
        ActivityStep("a", kind, state, "t", durationMs, null, startedAtMs = 1_000L)

    @Test
    fun runningCommandTurnsLongAtTheThreshold() {
        val running = step(StepKind.COMMAND, StepState.RUNNING)
        assertFalse(isLongTask(running, 1_000L + LONG_TASK_MS - 1))
        assertTrue(isLongTask(running, 1_000L + LONG_TASK_MS))
    }

    @Test
    fun finishedStepUsesItsOwnDurationAndReadsNeverGetACard() {
        assertFalse(isLongTask(step(StepKind.COMMAND, StepState.DONE, 2_000L), 999_000L))
        assertFalse(isLongTask(step(StepKind.FILE_READ, StepState.DONE, LONG_TASK_MS), 0L))
    }

    @Test
    fun timeWaitingForApprovalIsNotTaskTime() {
        val id = "approval-clock-test"
        com.airi.assistant.core.ApprovalClock.begin(id, 2_000L)
        // Still open: the wait grows with the clock.
        assertFalse(isLongTask(step(StepKind.COMMAND, StepState.RUNNING), 90_000L,
            com.airi.assistant.core.ApprovalClock.waitedBetween(id, 1_000L, 90_000L)))
        com.airi.assistant.core.ApprovalClock.end(id, 62_000L)
        org.junit.Assert.assertEquals(60_000L, com.airi.assistant.core.ApprovalClock.waitedBetween(id, 1_000L, 100_000L))
    }
}
