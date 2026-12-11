package com.airi.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserEvidenceProjectionTest {
    private fun event(type: String, preview: String? = "safe result") = CanonicalTaskEvent(
        eventId = "e:event:1",
        eventType = type,
        taskId = "task-1",
        taskRunId = "run-1",
        stepId = "step-1",
        actionId = "action-1",
        occurredAt = 10L,
        recordedAt = 11L,
        payloadPreview = preview,
        payloadRef = "artifact-1",
    )

    @Test
    fun toolEvidenceContainsOnlyUserSafeFields() {
        val evidence = UserEvidenceEntry.from(event("execution.tool_completed"))!!
        assertEquals(UserEvidenceEntry.Kind.TOOL, evidence.kind)
        assertEquals(UserEvidenceEntry.Status.COMPLETED, evidence.status)
        assertEquals("safe result", evidence.result)
        assertEquals("artifact-1", evidence.outputReference)
        assertFalse(evidence.javaClass.declaredFields.any { it.name == "provider" })
    }

    @Test
    fun approvalStateIsProjectedWithoutDiagnosticPayload() {
        val evidence = UserEvidenceEntry.from(event("execution.approval_rejected", "reason shown to user"))!!
        assertEquals(UserEvidenceEntry.Kind.APPROVAL, evidence.kind)
        assertEquals(UserEvidenceEntry.Approval.REJECTED, evidence.approval)
        assertEquals("reason shown to user", evidence.result)
    }

    @Test
    fun unscopedEventsAreNotUserEvidence() {
        assertTrue(UserEvidenceEntry.from(event("execution.completed").copy(taskId = null)) == null)
    }
}
