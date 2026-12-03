package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.ExecutionRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiPayloadContractTest {
    @Test
    fun nativeAttachmentPayloadHasMimeAndNonEmptyContent() {
        val request = ExecutionRequest(
            prompt = "analyze",
            inlineDataParts = listOf(
                ExecutionRequest.InlineDataPart(
                    mimeType = "application/pdf",
                    base64Data = "JVBERi0xLjQ=",
                    fileName = "report.pdf",
                    attachmentId = "pdf-1",
                )
            ),
        )
        assertTrue(GeminiPayloadContract.containsNonEmptyInlineContent(request))
        assertEquals("application/pdf", GeminiPayloadContract.descriptors(request).single().mimeType)
        assertTrue(GeminiPayloadContract.descriptors(request).single().encodedLength > 0)
    }

    @Test
    fun emptyPayloadCannotProduceContentEvidence() {
        val request = ExecutionRequest(
            prompt = "analyze",
            inlineDataParts = listOf(
                ExecutionRequest.InlineDataPart("", "", attachmentId = "empty")
            ),
        )
        assertFalse(GeminiPayloadContract.containsNonEmptyInlineContent(request))
    }

    @Test
    fun attachmentOnlyPayloadIsValidWithoutUserText() {
        val request = ExecutionRequest(
            prompt = "   ",
            imageParts = listOf(
                ExecutionRequest.ImagePart("image/png", "aW1hZ2U=", attachmentId = "image-1")
            ),
        )
        assertTrue(request.hasSendableContent())
        assertTrue(GeminiPayloadContract.containsNonEmptyInlineContent(request))
    }

    @Test
    fun noTextAndNoAttachmentRemainsInvalid() {
        assertFalse(ExecutionRequest(prompt = "\n\t").hasSendableContent())
        assertFalse(GeminiPayloadContract.containsNonEmptyInlineContent(ExecutionRequest(prompt = "")))
    }

    @Test
    fun malformedBase64IsNotContentEvenWhenNonEmpty() {
        val request = ExecutionRequest(
            prompt = "inspect",
            inlineDataParts = listOf(
                ExecutionRequest.InlineDataPart("application/pdf", "not-base64", attachmentId = "bad"),
            ),
        )
        assertFalse(GeminiPayloadContract.containsNonEmptyInlineContent(request))
    }

    @Test
    fun validOfficeMimeIsPreservedAsNativeInlineContent() {
        val request = ExecutionRequest(
            prompt = "inspect",
            inlineDataParts = listOf(
                ExecutionRequest.InlineDataPart(
                    mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    base64Data = "Ynl0ZXM=",
                    fileName = "data.xlsx",
                    attachmentId = "xlsx-1",
                ),
            ),
        )
        assertTrue(GeminiPayloadContract.containsNonEmptyInlineContent(request))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            GeminiPayloadContract.descriptors(request).single().mimeType,
        )
    }

    @Test
    fun base64MustBeCanonicalAndDecodeToBytes() {
        assertTrue(Base64PayloadValidator.isValid("YQ=="))
        assertFalse(Base64PayloadValidator.isValid("YQ"))
        assertFalse(Base64PayloadValidator.isValid("YQ=!"))
        assertFalse(Base64PayloadValidator.isValid(""))
    }
}
