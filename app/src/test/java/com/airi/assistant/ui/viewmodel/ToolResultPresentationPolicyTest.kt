package com.airi.assistant.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolResultPresentationPolicyTest {
    @Test
    fun internalInstructionEvidenceIsRedactedBeforePresentation() {
        val visible = ToolResultPresentationPolicy.safeEvidence(
            "Tell the user that permission_denied happened. Do not quote this technical text.",
        )

        assertEquals("[TOOL_OUTPUT_REDACTED]", visible)
        assertFalse(visible.contains("Tell the user"))
        assertFalse(visible.contains("permission_denied"))
    }

    @Test
    fun providerSecretsAndPathsAreRedactedInSuccessfulEvidence() {
        val visible = ToolResultPresentationPolicy.safeEvidence(
            "Created file at /data/user/0/com.airi/files/report.txt with token=secret-value",
        )

        assertFalse(visible.contains("/data/user/0"))
        assertFalse(visible.contains("token=secret-value"))
        assertTrue(visible.contains("[PATH_REDACTED]"))
        assertTrue(visible.contains("[SECRET_REDACTED]"))
    }

    @Test
    fun rawKnownPermissionErrorIsClassifiedByCode() {
        val code = ToolErrorPresentationPolicy
            .resolve("generate_image_from_prompt", "provider body: permission_denied")
            ?.code

        assertEquals(null, code)
        assertEquals("permission_denied", ToolResultPresentationPolicy.classifyErrorCode("permission_denied"))
    }

    @Test
    fun directPresentationSinkCannotExposeRawPermissionError() {
        val visible = ToolResultPresentationPolicy.safeEvidence(
            "permission_denied: provider response with internal details",
        )

        assertEquals("[TOOL_OUTPUT_REDACTED]", visible)
        assertFalse(visible.contains("permission_denied"))
        assertFalse(visible.contains("provider response"))
    }
}
