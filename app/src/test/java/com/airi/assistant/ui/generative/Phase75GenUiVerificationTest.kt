package com.airi.assistant.ui.generative

import com.airi.assistant.agent.durable.DurableTask
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.durable.RejectionReason
import com.airi.assistant.agent.durable.TaskContinuityCommand
import com.airi.assistant.agent.durable.TaskContinuityCommandGate
import com.airi.assistant.agent.durable.TaskContinuityDecision
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 7.5 regression checks against the production GenUI and continuity contracts. */
class Phase75GenUiVerificationTest {
    private val tree = "{\"version\":1,\"title\":\"Review\",\"blocks\":[{\"type\":\"stat\",\"id\":\"value\",\"value\":\"1\"}]}"

    private fun validDocument() = GenUiDocument(
        documentId = "doc-75", schemaVersion = 1, rendererVersion = "renderer-1",
        taskId = "task-75", taskRunId = "run-75", messageId = 75L,
        componentTree = tree,
        actionDefinitions = listOf(
            GenUiActionDefinition("inspect", "value", "local.inspect"),
            GenUiActionDefinition("approval", "value", "approval.decide"),
        ),
        validationStatus = GenUiValidationStatus.VALID,
        createdAt = 1_000L,
    )

    @Test
    fun actionContractsRejectUnregisteredOrBlockedContractsAndPermitApprovalContract() {
        assertTrue(GenUiActionContracts.ALLOWED.contains("approval.decide"))
        assertFalse(GenUiActionContracts.ALLOWED.contains("tool.execute"))
        assertFalse(GenUiActionContracts.ALLOWED.contains("device.delete"))
        assertTrue(runCatching {
            GenUiActionDefinition("unregistered", "value", "tool.execute")
        }.isFailure)
        assertTrue(runCatching {
            GenUiActionDefinition("blocked", "value", "device.delete")
        }.isFailure)
        assertEquals("approval.decide", GenUiActionDefinition("approval", "value", "approval.decide").contract)
    }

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

    @Test
    fun reopenedConversationCanRestoreAndRecompilePersistedGenUiDocument() {
        val root = Files.createTempDirectory("genui-phase75-restore").toFile()
        val firstSessionStore = GenUiDocumentStore(root)
        val original = validDocument()
        assertTrue(firstSessionStore.save(original))

        // A new store models reopening after the original conversation/view-model is gone.
        val reopenedStore = GenUiDocumentStore(root)
        val restored = reopenedStore.load("task-75", "doc-75")
        assertNotNull(restored)
        assertEquals(original, restored)
        assertTrue(restored!!.compileForRender() is GenerativeUiCompileResult.Accepted)
        assertTrue(restored.actionDefinitions.any { it.contract == "approval.decide" })
    }

}
