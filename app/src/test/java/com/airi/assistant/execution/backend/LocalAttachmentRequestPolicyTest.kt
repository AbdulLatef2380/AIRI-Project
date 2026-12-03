package com.airi.assistant.execution.backend

import com.airi.assistant.execution.ExecutionRequest
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LocalAttachmentRequestPolicyTest {
    @Test
    fun nativePartsAreRejectedInsteadOfBeingSilentlyDropped() {
        val request = ExecutionRequest(
            prompt = "summarize",
            localPrompt = "User: summarize\nAssistant:",
            imageParts = listOf(ExecutionRequest.ImagePart("image/png", "aW1hZ2U=")),
        )

        assertNotNull(LocalAttachmentRequestPolicy.rejectionReason(request))
    }

    @Test
    fun stagedTextDoesNotRequireNativeParts() {
        val request = ExecutionRequest(
            prompt = "summarize",
            localPrompt = "User: document text\nAssistant:",
        )

        assertNull(LocalAttachmentRequestPolicy.rejectionReason(request))
    }
}
