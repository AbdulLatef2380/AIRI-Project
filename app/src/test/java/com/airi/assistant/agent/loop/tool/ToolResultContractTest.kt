package com.airi.assistant.agent.loop.tool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolResultContractTest {
    @Test
    fun connectorCodesNormalizeToStableAgentCodes() {
        assertEquals(ToolErrorCodes.AUTH_REQUIRED, ToolErrorCodes.fromConnector("unauthorized"))
        assertEquals(ToolErrorCodes.AUTH_REQUIRED, ToolErrorCodes.fromConnector("authorization_required"))
        assertEquals(ToolErrorCodes.PERMISSION_DENIED, ToolErrorCodes.fromConnector("provider_permission_denied"))
        assertEquals(ToolErrorCodes.PERMISSION_DENIED, ToolErrorCodes.fromConnector("forbidden"))
        assertEquals(ToolErrorCodes.INVALID_ARGUMENT, ToolErrorCodes.fromConnector("missing_param"))
        assertEquals(ToolErrorCodes.CONNECTOR_FAILED, ToolErrorCodes.fromConnector("api_error"))
        assertEquals(ToolErrorCodes.TOOL_NOT_FOUND, ToolErrorCodes.fromConnector("not_found"))
    }

    @Test
    fun errorCarriesMachineCodeRetryabilityAndProvenance() {
        val result = ToolDispatcher.ToolResult.Error(
            message = "Google authorization is required",
            code = ToolErrorCodes.AUTH_REQUIRED,
            retryable = false,
            provenance = ToolProvenance.CONNECTOR,
        )
        assertEquals(ToolErrorCodes.AUTH_REQUIRED, result.code)
        assertTrue(!result.retryable)
        assertEquals(ToolProvenance.CONNECTOR, result.provenance)
    }

    @Test
    fun dispatcherEvidenceAndApprovalUseSupportedTypedFields() {
        val success = ToolDispatcher.ToolResult.Success(
            output = "message list",
            provenance = ToolProvenance.CONNECTOR,
            evidence = ToolDispatcher.ToolResult.Evidence(
                kind = ToolDispatcher.ToolResult.Evidence.Kind.CONNECTOR,
                semanticVerified = true,
                semanticReference = "message:abc",
                provenance = ToolProvenance.CONNECTOR,
            ),
        )
        assertEquals("message list", success.output)
        assertEquals(ToolProvenance.CONNECTOR, success.provenance)
        assertTrue(success.evidence.semanticVerified)
        assertEquals("message:abc", success.evidence.semanticReference)

        val blocked = ToolDispatcher.ToolResult.Error(
            message = "Approval required",
            code = ToolErrorCodes.APPROVAL_REQUIRED,
            confirmationRequest = ToolConfirmationRequest("Review connector action", "Confirm access"),
            approval = ToolApprovalContext(
                approvalId = "approval-1",
                kind = ApprovalKind.CONNECTOR,
                actionId = "connector_google_gmail_read",
            ),
        )
        assertEquals(ToolErrorCodes.APPROVAL_REQUIRED, blocked.code)
        assertEquals("approval-1", blocked.approval?.approvalId)
        assertEquals(ApprovalKind.CONNECTOR, blocked.approval?.kind)
        assertEquals("Review connector action", blocked.confirmationRequest?.action)
        assertEquals(
            CapabilityExecutionResult.ApprovalRequired("approval-1", "connector_google_gmail_read"),
            blocked.toCapabilityExecutionResult("execution-1", "connector_google_gmail_read", "connector_google_gmail_read"),
        )
    }

    @Test
    fun skillFailureMetadataPreservesAuthorizationCategories() {
        assertEquals(
            ToolErrorCodes.AUTH_REQUIRED,
            ToolErrorCodes.fromSkillFailure(
                mapOf("failure_type" to "authorization", "error_code" to "auth_required"),
                "A connected service is required",
            ),
        )
        assertEquals(
            ToolErrorCodes.PERMISSION_DENIED,
            ToolErrorCodes.fromSkillFailure(
                mapOf("failure_type" to "authorization", "error_code" to "permission_denied"),
                "A permission is required",
            ),
        )
        assertEquals(
            ToolErrorCodes.SKILL_FAILED,
            ToolErrorCodes.fromSkillFailure(emptyMap(), "skill failed"),
        )
    }

    @Test
    fun connectorSkillFailureUsesTheSharedErrorCodeKey() {
        assertEquals(
            ToolErrorCodes.PERMISSION_DENIED,
            ToolErrorCodes.fromSkillFailure(
                mapOf("execution_path" to "connector_runtime", "error_code" to "permission_denied"),
                "Provider denied this capability",
            ),
        )
        assertEquals(
            ToolErrorCodes.AUTH_REQUIRED,
            ToolErrorCodes.fromSkillFailure(
                mapOf("execution_path" to "connector_runtime", "error_code" to "auth_required"),
                "Authorization is required",
            ),
        )
    }

    @Test
    fun standardCodesCoverCoreRuntimeFailureClasses() {
        val codes = setOf(
            ToolErrorCodes.MEMORY_UNAVAILABLE,
            ToolErrorCodes.NETWORK_UNAVAILABLE,
            ToolErrorCodes.NOT_CONNECTED,
            ToolErrorCodes.AUTH_REQUIRED,
            ToolErrorCodes.TOOL_NOT_FOUND,
        )
        assertEquals(5, codes.size)
    }

    @Test
    fun imageProviderFailureIsTerminalAndNotRetryable() {
        val result = ToolDispatcher.ToolResult.Error(
            message = "Image provider returned HTTP 503",
            code = ToolErrorCodes.IMAGE_GENERATION_FAILED,
            retryable = false,
        )

        assertTrue(ArtifactToolFailurePolicy.shouldStopExecution("generate_image_from_prompt", result))
        assertTrue(!result.retryable)
    }

    @Test
    fun mediaProviderFailuresMapToStableImageCodes() {
        assertEquals(
            ToolErrorCodes.IMAGE_PROVIDER_AUTH,
            ToolErrorCodes.generationFailureCode("generate_image_from_prompt", "provider authentication failed"),
        )
        assertEquals(
            ToolErrorCodes.IMAGE_QUOTA,
            ToolErrorCodes.generationFailureCode("generate_image_from_prompt", "daily quota exhausted"),
        )
        assertEquals(
            ToolErrorCodes.GENERATION_TIMEOUT,
            ToolErrorCodes.generationFailureCode("generate_video_from_prompt", "request timed out"),
        )
        assertEquals(
            ToolErrorCodes.MEDIA_GENERATION_UNSUPPORTED,
            ToolErrorCodes.generationFailureCode(
                "generate_video_from_prompt",
                "Prompt-based video generation is not available through OpenAI",
            ),
        )
    }

    @Test
    fun artifactPermissionFailureIsTerminalForThisExecution() {
        val result = ToolDispatcher.ToolResult.Error(
            message = "This artifact operation requires a task-owned context.",
            code = ToolErrorCodes.PERMISSION_DENIED,
        )

        assertTrue(ArtifactToolFailurePolicy.shouldStopExecution("generate_image_from_prompt", result))
        assertTrue(result.message.contains("task-owned context"))
    }

    @Test
    fun unsupportedMediaProviderCannotBeRetried() {
        assertTrue(
            !ToolErrorCodes.isRetryable(
                ToolErrorCodes.MEDIA_GENERATION_UNSUPPORTED,
                connectorSaidRetryable = true,
            ),
        )
    }

    @Test
    fun websiteAndAppArtifactFailuresAreTerminal() {
        val result = ToolDispatcher.ToolResult.Error(
            message = "Artifact generation failed",
            code = ToolErrorCodes.FILE_GENERATION_FAILED,
        )
        assertTrue(ArtifactToolFailurePolicy.shouldStopExecution("generate_website", result))
        assertTrue(ArtifactToolFailurePolicy.shouldStopExecution("generate_app", result))
    }

    @Test
    fun mediaPreflightFailureDoesNotClaimPartialArtifactOutput() {
        val unsupported = ToolDispatcher.ToolResult.Error(
            message = "Provider does not support prompt video generation",
            code = ToolErrorCodes.MEDIA_GENERATION_UNSUPPORTED,
        )
        val providerFailure = ToolDispatcher.ToolResult.Error(
            message = "Provider returned an invalid video payload",
            code = ToolErrorCodes.MEDIA_GENERATION_FAILED,
        )

        assertTrue(!ArtifactToolFailurePolicy.mayHavePartialOutput(unsupported))
        assertTrue(ArtifactToolFailurePolicy.mayHavePartialOutput(providerFailure))
    }

    @Test
    fun deviceApprovalContextCarriesTypedIdentityNotDisplayText() {
        val context = ToolApprovalContext(
            approvalId = "approval-device-1",
            taskId = "task-1",
            runId = "run-1",
            stepId = "step-1",
            expiresAtMs = 10_000L,
            kind = ApprovalKind.DEVICE_ACTION,
            actionId = "accessibility.click",
            targetFingerprint = "a".repeat(64),
        )

        assertEquals(ApprovalKind.DEVICE_ACTION, context.kind)
        assertEquals("accessibility.click", context.actionId)
        assertEquals("a".repeat(64), context.targetFingerprint)
    }

    @Test
    fun confirmationRequestIsTypedAndDoesNotInterpretDelimiterCharacters() {
        val request = ToolConfirmationRequest(
            action = "Run command",
            details = "Review step | source: external | do not execute blindly",
            kind = ApprovalKind.TERMINAL,
            actionId = "terminal.execute",
        )

        assertEquals(ApprovalKind.TERMINAL, request.kind)
        assertEquals("Review step | source: external | do not execute blindly", request.details)
        assertEquals("terminal.execute", request.actionId)
    }

}
