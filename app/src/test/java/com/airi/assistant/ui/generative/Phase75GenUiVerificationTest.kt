package com.airi.assistant.ui.generative

import com.airi.assistant.agent.durable.DurableTask
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.durable.RejectionReason
import com.airi.assistant.agent.durable.TaskContinuityCommand
import com.airi.assistant.agent.durable.TaskContinuityCommandGate
import com.airi.assistant.agent.durable.TaskContinuityDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 7.5 regression checks against the production GenUI and continuity contracts. */
class Phase75GenUiVerificationTest {
    @Test
    fun restoredActionMustStillMatchExactTrustedMessageSource() {
        val action = GenerativeUiAction(
            id = "inspect", sourceExecutionId = "exec-75", sourceMessageId = "75",
            sourceTaskId = "task-75", sourceRunId = "run-75",
        )
        val trustedSource = GenerativeUiActionSourceIdentity("task-75", "run-75", "75", "exec-75", true)
        assertTrue(GenerativeUiActionSourceGate.matches(action, trustedSource))
        assertFalse(GenerativeUiActionSourceGate.matches(action.copy(id = "unregistered"), trustedSource.copy(executionId = "other-exec")))
        assertFalse(GenerativeUiActionSourceGate.matches(action, trustedSource.copy(isAssistantMessage = false)))
        assertFalse(GenerativeUiActionSourceGate.matches(action.copy(sourceRunId = "old-run"), trustedSource))
    }

    @Test
    fun continuationRejectsStaleStateVersion() {
        val task = DurableTask(
            id = "task-75", title = "Paused", description = "test", agentId = "agent",
            input = "continue", plan = emptyList(), status = DurableTaskStatus.PAUSED,
            stateVersion = 9L,
        )
        val decision = TaskContinuityCommandGate.decide(
            TaskContinuityCommand.ContinueExistingTask("75", task.id, expectedStateVersion = 8L),
            mapOf(task.id to task),
        )
        assertEquals(RejectionReason.STALE_STATE_VERSION, (decision as TaskContinuityDecision.Rejected).reason)
    }
}
