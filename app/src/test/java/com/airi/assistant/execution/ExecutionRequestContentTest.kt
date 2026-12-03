package com.airi.assistant.execution

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionRequestContentTest {
    private fun image(id: String) = ExecutionRequest.ImagePart(
        mimeType = "image/jpeg",
        base64Data = "aW1hZ2U=",
        attachmentId = id,
    )

    @Test
    fun textOnlyAndTextWithAttachmentsRemainSendable() {
        assertTrue(ExecutionRequest(prompt = "describe this").hasSendableContent())
        assertTrue(ExecutionRequest(prompt = "describe this", imageParts = listOf(image("one"))).hasSendableContent())
    }

    @Test
    fun oneOrManyAttachmentsAreSendableWithoutInstruction() {
        assertTrue(ExecutionRequest(prompt = "", imageParts = listOf(image("one"))).hasSendableContent())
        assertTrue(ExecutionRequest(prompt = "  ", imageParts = listOf(image("one"), image("two"))).hasSendableContent())
    }

    @Test
    fun whitespaceOnlyWithoutAttachmentIsRejected() {
        val request = ExecutionRequest(prompt = " \n\t")
        assertFalse(request.hasSendableContent())
        assertNotNull(request.sendableContentError())
    }

    @Test
    fun invalidEmptyAttachmentDoesNotMakeRequestSendable() {
        val request = ExecutionRequest(
            prompt = "",
            inlineDataParts = listOf(ExecutionRequest.InlineDataPart("", "", attachmentId = "empty")),
        )
        assertFalse(request.hasSendableContent())
        assertNotNull(request.sendableContentError())
        assertNull(ExecutionRequest(prompt = "ok").sendableContentError())
    }
}
