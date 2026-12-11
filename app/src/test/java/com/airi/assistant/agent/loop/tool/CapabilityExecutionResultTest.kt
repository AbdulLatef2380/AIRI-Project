package com.airi.assistant.agent.loop.tool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityExecutionResultTest {
    @Test
    fun dispatcherSuccessBecomesVerifiedOrUnverifiedTypedOutput() {
        val result = ToolDispatcher.ToolResult.Success(
            output = "artifact",
            provenance = ToolProvenance.BUILTIN,
            evidence = ToolDispatcher.ToolResult.Evidence(
                kind = ToolDispatcher.ToolResult.Evidence.Kind.FILE_DIFF,
                artifactId = "artifact-1",
                semanticVerified = true,
                provenance = ToolProvenance.BUILTIN,
            ),
        ).toCapabilityExecutionResult("exec-1", "action-1", "generate_pdf")

        assertTrue(result is CapabilityExecutionResult.Success)
        val success = result as CapabilityExecutionResult.Success
        assertEquals("artifact-1", success.output.artifactId)
        assertTrue(success.output.verified)
        assertEquals("file_diff", success.output.evidenceKind)
    }

    @Test
    fun approvalIsNotCollapsedIntoGenericFailure() {
        val result = ToolDispatcher.ToolResult.Error(
            message = "approval",
            code = ToolErrorCodes.APPROVAL_REQUIRED,
            confirmationRequest = ToolConfirmationRequest("Confirm", "Details"),
        ).toCapabilityExecutionResult("exec-1", "action-1", "calendar_create")

        assertEquals(
            CapabilityExecutionResult.ApprovalRequired("action-1", "action-1"),
            result,
        )
    }

    @Test
    fun durableCalendarApprovalPreservesItsExactApprovalIdentity() {
        val result = ToolDispatcher.ToolResult.Error(
            message = "Calendar proposal is awaiting review",
            code = ToolErrorCodes.APPROVAL_REQUIRED,
            approval = ToolApprovalContext(
                approvalId = "approval-calendar-1",
                taskId = "task-1",
                runId = "run-1",
                stepId = "step-1",
                kind = ApprovalKind.CALENDAR_CREATE,
                actionId = "action-1",
            ),
        )

        assertEquals(
            CapabilityExecutionResult.ApprovalRequired("approval-calendar-1", "action-1"),
            result.toCapabilityExecutionResult("exec-1", "action-1", "calendar_create"),
        )
        assertEquals("approval-calendar-1", result.approval?.approvalId)
        assertEquals(ApprovalKind.CALENDAR_CREATE, result.approval?.kind)
    }

    @Test
    fun authAndNotReadyRemainDistinctFromUnsupported() {
        val auth = ToolDispatcher.ToolResult.Error("auth", ToolErrorCodes.AUTH_REQUIRED)
            .toCapabilityExecutionResult("exec", "action", "connector_google")
        val notReady = ToolDispatcher.ToolResult.Error("offline", ToolErrorCodes.NOT_CONNECTED)
            .toCapabilityExecutionResult("exec", "action", "connector_google")
        val unsupported = ToolDispatcher.ToolResult.Error("unsupported", ToolErrorCodes.UNSUPPORTED)
            .toCapabilityExecutionResult("exec", "action", "generate_video")

        assertTrue(auth is CapabilityExecutionResult.Unauthorized)
        assertTrue(notReady is CapabilityExecutionResult.NotReady)
        assertTrue(unsupported is CapabilityExecutionResult.Unsupported)
    }
}
