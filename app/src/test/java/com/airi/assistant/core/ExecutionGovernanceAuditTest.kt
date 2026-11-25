package com.airi.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExecutionGovernanceAuditTest {
    @Test fun redactionDropsFreeTextAndBoundsIdentityFields() {
        val safe = ExecutionGovernanceAudit(
            type = GovernanceAuditType.POLICY_DECISION,
            decision = "allow\nsecret-text",
            actorId = "user id with raw info",
            reasonCode = "denied because /home/private/file",
            actionId = "action-1",
            scope = "shell command with args",
            timestampMs = -5L,
            expiresAtMs = -1L,
        ).redacted()
        assertEquals("UNSPECIFIED", safe.decision)
        assertEquals("unknown", safe.actorId)
        assertEquals("UNSPECIFIED", safe.reasonCode)
        assertEquals("UNSPECIFIED", safe.scope)
        assertEquals(0L, safe.timestampMs)
        assertNull(safe.expiresAtMs)
    }

    @Test fun typedGovernanceSurvivesTraceArchiveRoundTrip() {
        val source = ExecutionTraceBuffer().apply { begin("exec-1") }
        val audit = ExecutionGovernanceAudit(
            type = GovernanceAuditType.APPROVAL_APPROVED,
            decision = "APPROVED",
            actorId = "user",
            reasonCode = "user_approved",
            actionId = "approval-1",
            approvalId = "approval-1",
            scope = "CONNECTOR_SEND",
            expiresAtMs = System.currentTimeMillis() + 60_000L,
        )
        val event = source.append(
            executionId = "exec-1",
            kind = ExecutionTraceKind.APPROVAL_APPROVED,
            summary = "Approved",
            actionId = audit.actionId,
            governance = audit,
        )!!
        val decoded = ExecutionTraceArchive.eventFromJson(ExecutionTraceArchive.eventToJson(event))
        assertEquals(GovernanceAuditType.APPROVAL_APPROVED, decoded.governance?.type)
        assertEquals("APPROVED", decoded.governance?.decision)
        assertEquals("USER_APPROVED", decoded.governance?.reasonCode)
        assertEquals("approval-1", decoded.governance?.approvalId)
    }
}
