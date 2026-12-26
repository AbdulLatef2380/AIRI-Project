package com.airi.assistant.agent.durable

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DurableUiActionStateTest {
    private val gson = Gson()

    private fun runningTask() = DurableTask(
        id = "task-1",
        title = "Task",
        description = "test",
        agentId = "agent",
        input = "test",
        plan = listOf(TaskPlanStep(id = "step-1", title = "Run")),
    ).beginRun("run-1", "step-1", nowMs = 1_000L)

    private fun state(phase: DurableUiActionPhase = DurableUiActionPhase.STAGED) = DurableUiActionState(
        sourceTaskId = "task-1",
        sourceRunId = "run-1",
        sourceMessageId = "42",
        sourceExecutionId = "exec-1",
        actionId = "submit",
        source = DurableUiActionSource.GENERATIVE_UI,
        schemaVersion = 1,
        phase = phase,
        executionTaskId = if (phase == DurableUiActionPhase.STAGED) null else "task-2",
        executionRunId = if (phase == DurableUiActionPhase.STAGED) null else "run-2",
    )

    @Test fun stageRejectsWrongSourceAndAllowsRestagingAnUnsentAction() {
        val task = runningTask()
        assertNull(DurableUiActionStateGate.stage(task, state().copy(sourceTaskId = "other")))
        assertNull(DurableUiActionStateGate.stage(task, state().copy(sourceRunId = "old-run")))
        assertNull(DurableUiActionStateGate.stage(task, state().copy(schemaVersion = 2)))
        val staged = DurableUiActionStateGate.stage(task, state())!!
        assertEquals(1, DurableUiActionStateGate.stage(staged, state())!!.generativeUiActions.size)
        assertNull(DurableUiActionStateGate.stage(staged, state().copy(sourceExecutionId = "other")))
    }

    @Test fun failedActionMayBeRetriedButInFlightMayNot() {
        val staged = DurableUiActionStateGate.stage(runningTask(), state())!!
        val claimed = DurableUiActionStateGate.transition(staged, state(DurableUiActionPhase.CLAIMED))!!
        assertNull(DurableUiActionStateGate.stage(claimed, state()))
        val failed = DurableUiActionStateGate.transition(claimed, state(DurableUiActionPhase.FAILED))!!
        assertEquals(DurableUiActionPhase.STAGED, DurableUiActionStateGate.stage(failed, state())!!.generativeUiActions.single().phase)
        val settled = DurableUiActionStateGate.settleInterrupted(claimed) { DurableTaskStatus.RUNNING }!!
        assertEquals(DurableUiActionPhase.FAILED, settled.generativeUiActions.single().phase)
        assertNull(DurableUiActionStateGate.settleInterrupted(claimed) { DurableTaskStatus.WAITING_EXTERNAL })
    }

    @Test fun actionMustFollowStagedClaimedTerminalAndCannotReplay() {
        val staged = DurableUiActionStateGate.stage(runningTask(), state())!!
        assertNull(DurableUiActionStateGate.transition(staged, state(DurableUiActionPhase.COMPLETED)))
        val claimed = DurableUiActionStateGate.transition(staged, state(DurableUiActionPhase.CLAIMED))!!
        val completed = DurableUiActionStateGate.transition(claimed, state(DurableUiActionPhase.COMPLETED))!!
        assertNull(DurableUiActionStateGate.transition(completed, state(DurableUiActionPhase.CLAIMED)))
        assertNull(DurableUiActionStateGate.stage(completed, state()))
    }

    @Test fun restoredAggregateRetainsConsumedIdentityWithoutSensitiveFields() {
        val staged = DurableUiActionStateGate.stage(runningTask(), state())!!
        val claimed = DurableUiActionStateGate.transition(staged, state(DurableUiActionPhase.CLAIMED))!!
        val restored = gson.fromJson(gson.toJson(claimed), DurableTask::class.java).withDeserializationDefaults()
        assertEquals(claimed.generativeUiActions, restored.generativeUiActions)
        assertNull(DurableUiActionStateGate.stage(restored, state()))
        val serializedState = gson.toJson(restored.generativeUiActions)
        assertFalse(serializedState.contains("prompt"))
        assertFalse(serializedState.contains("secret"))
    }

    @Test fun transitionRejectsChangedSourceIdentityAndWrongExecutionOwner() {
        val staged = DurableUiActionStateGate.stage(runningTask(), state())!!
        assertNull(DurableUiActionStateGate.transition(staged, state(DurableUiActionPhase.CLAIMED).copy(sourceExecutionId = "other")))
        val claimed = DurableUiActionStateGate.transition(staged, state(DurableUiActionPhase.CLAIMED))!!
        assertNull(DurableUiActionStateGate.transition(claimed, state(DurableUiActionPhase.COMPLETED).copy(executionRunId = "run-3")))
        assertTrue(claimed.generativeUiActions.single().phase == DurableUiActionPhase.CLAIMED)
    }

    @Test fun uuidMessageIdentityIsAcceptedWithoutNumericConversion() {
        val uuidState = state().copy(sourceMessageId = "550e8400-e29b-41d4-a716-446655440000")
        val staged = DurableUiActionStateGate.stage(runningTask(), uuidState)
        assertEquals(uuidState, staged?.generativeUiActions?.single())
    }
}
