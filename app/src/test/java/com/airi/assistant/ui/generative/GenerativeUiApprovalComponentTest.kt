package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GenerativeUiApprovalComponentTest {
    @Test
    fun approvalSchemaCarriesDurableCoordinatesAndAllDecisionActions() {
        val source = """
            ```airi-ui
            {"version":1,"blocks":[{"type":"approval","id":"review","approvalId":"approval-1","taskId":"task-1","executionId":"exec-1","runId":"run-1","stepId":"step-1","actionId":"write_file","phase":"WAITING","expiresAt":4102444800000,"approveActionId":"approve","denyActionId":"deny","denyWithNoteActionId":"deny-note","alternativeActionId":"alternative"}]}
            ```
        """.trimIndent()

        val compiled = GenerativeUiCompiler.compile(source) ?: error("approval schema should compile")
        val block = compiled.document.blocks.single() as GenerativeUiBlock.Approval
        assertEquals("approval-1", block.approvalId)
        assertEquals("task-1", block.taskId)
        assertEquals(ApprovalPhase.WAITING, block.phase)
        assertEquals("deny-note", block.denyWithNoteActionId)

        val valid = GenerativeUiCompiler.rebuildAction(
            source,
            GenerativeUiAction(
                id = "approve",
                fields = mapOf("approvalId" to "approval-1", "phase" to "APPROVED"),
                schemaVersion = 1,
            ),
        )
        assertEquals("approval-1", valid?.fields?.get("approvalId"))
        val withNote = GenerativeUiCompiler.rebuildAction(
            source,
            GenerativeUiAction(
                id = "deny-note",
                fields = mapOf("approvalId" to "approval-1", "phase" to "DENIED", "note" to "not now"),
                schemaVersion = 1,
            ),
        )
        assertEquals("not now", withNote?.fields?.get("note"))
        assertNull(
            GenerativeUiCompiler.rebuildAction(
                source,
                GenerativeUiAction(
                    id = "deny-note",
                    fields = mapOf("approvalId" to "approval-1", "phase" to "DENIED", "note" to " "),
                    schemaVersion = 1,
                ),
            ),
        )
        val stale = GenerativeUiCompiler.rebuildAction(
            source,
            GenerativeUiAction(
                id = "approve",
                fields = mapOf("approvalId" to "other", "phase" to "APPROVED"),
                schemaVersion = 1,
            ),
        )
        assertNull(stale)
    }

    @Test
    fun approvalPhaseIsScopedAndCanBeUpdatedWithoutGrantingAuthority() {
        val store = GenerativeUiStateStore()
        val key = GenerativeUiStateStore.key("message-1", "review")
        assertNull(store.approvalPhase(key, "approval-1"))
        store.setApprovalPhase(key, "approval-1", ApprovalPhase.APPROVED)
        assertEquals(ApprovalPhase.APPROVED, store.approvalPhase(key, "approval-1"))
        assertNull(store.approvalPhase(GenerativeUiStateStore.key("message-2", "review"), "approval-1"))
    }
}
