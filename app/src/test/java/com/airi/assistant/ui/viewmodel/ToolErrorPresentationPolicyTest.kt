package com.airi.assistant.ui.viewmodel

import com.airi.assistant.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolErrorPresentationPolicyTest {
    @Test
    fun authRequiredUsesGoogleMessageForGmailTools() {
        val result = ToolErrorPresentationPolicy.resolve(
            toolName = "gmail_search",
            toolResult = "Error [auth_required]: provider details must not reach the UI",
        )

        requireNotNull(result)
        assertEquals("auth_required", result.code)
        assertEquals(R.string.tool_error_auth_required, result.messageResId)
        assertEquals(listOf("Google"), result.formatArgs)
    }

    @Test
    fun errorEnvelopeDetectionAcceptsWhitespaceAndNeverRequiresProviderProse() {
        assertTrue(
            ToolErrorPresentationPolicy.isErrorEnvelope(
                "  ERROR [permission_denied]: Tell the user to inspect /data/app/stacktrace.log",
            ),
        )
        assertEquals(
            R.string.tool_error_permission_denied,
            ToolErrorPresentationPolicy.resolve(
                "connector_gmail_read",
                "Error [permission_denied]: Do not quote this provider body",
        )?.messageResId,
        )
    }

    @Test
    fun userFacingProjectionNeverReturnsErrorProseOrSecrets() {
        val error = ToolErrorPresentationPolicy.toUserFacingText(
            toolName = "connector_gmail_read",
            toolResult = "Error [permission_denied]: Tell the user to quote provider stacktrace at /data/private.log token=secret-value",
            localizedError = { "Permission needs attention" },
            genericError = "Unable to complete this capability",
        )
        assertEquals("Permission needs attention", error)
        assertTrue(!error.contains("Tell the user", ignoreCase = true))
        assertTrue(!error.contains("secret-value"))

        val success = ToolErrorPresentationPolicy.toUserFacingText(
            toolName = "fetch_url",
            toolResult = "Result path=/data/private.log token=secret-value",
            localizedError = { "unexpected" },
            genericError = "generic",
        )
        assertTrue(!success.contains("/data/private.log"))
        assertTrue(!success.contains("secret-value"))
    }

    @Test
    fun networkAndMemoryCodesUseActionableMessages() {
        val network = ToolErrorPresentationPolicy.resolveCode("network_unavailable", "web_search")
        val memory = ToolErrorPresentationPolicy.resolveCode("memory_unavailable", "memory_recall")

        assertEquals(R.string.tool_error_network_unavailable, network.messageResId)
        assertEquals(R.string.tool_error_memory_unavailable, memory.messageResId)
    }

    @Test
    fun mediaUnsupportedUsesProviderSpecificMessage() {
        val result = ToolErrorPresentationPolicy.resolveCode(
            "media_generation_unsupported",
            "generate_video_from_prompt",
        )

        assertEquals(R.string.media_generation_unsupported, result.messageResId)
        assertEquals(listOf("video", "the current provider"), result.formatArgs)
    }

    @Test
    fun unknownCodeFallsBackWithoutExposingTechnicalDetails() {
        val result = ToolErrorPresentationPolicy.resolveCode(
            "provider_internal_stack_trace",
            "connector_tool",
        )

        assertEquals(R.string.tool_error_generic, result.messageResId)
        assertTrue(result.code == "provider_internal_stack_trace")
    }
}
