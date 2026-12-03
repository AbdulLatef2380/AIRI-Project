package com.airi.assistant.execution.cloud

import com.airi.assistant.execution.ExecutionRequest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeProviderPayloadContractTest {
    private fun request() = ExecutionRequest(
        prompt = "Inspect these files",
        imageParts = listOf(
            ExecutionRequest.ImagePart("image/png", "aW1hZ2U=", "image-1"),
        ),
        inlineDataParts = listOf(
            ExecutionRequest.InlineDataPart(
                mimeType = "application/pdf",
                base64Data = "JVBERi0xLjQ=",
                fileName = "report.pdf",
                attachmentId = "pdf-1",
            ),
        ),
    )

    @Test
    fun openAiResponsesContainsInputImageAndInputFile() {
        val body = OpenAIResponsesPayloadContract.buildRequestBody(request(), "gpt-4.1")
        assertTrue(OpenAIResponsesPayloadContract.requiresResponses(request()))
        assertTrue(OpenAIResponsesPayloadContract.containsNonEmptyContent(request()))
        assertTrue(body.contains("\"type\":\"input_image\""))
        assertTrue(body.contains("\"type\":\"input_file\""))
        assertTrue(body.contains("application/pdf"))
        assertTrue(body.contains("report.pdf"))
    }

    @Test
    fun anthropicUsesImageAndPdfDocumentBlocks() {
        val body = AnthropicPayloadContract.buildRequestBody(request(), "claude-sonnet-4-5")
        assertTrue(AnthropicPayloadContract.containsNonEmptyContent(request()))
        assertTrue(body.contains("\"type\":\"image\""))
        assertTrue(body.contains("\"type\":\"document\""))
        assertTrue(body.contains("\"media_type\":\"application/pdf\""))
    }

    @Test
    fun anthropicRejectsNonPdfNativeFileParts() {
        val office = request().copy(
            imageParts = emptyList(),
            inlineDataParts = listOf(
                ExecutionRequest.InlineDataPart(
                    mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    base64Data = "ZG9j",
                    fileName = "brief.docx",
                    attachmentId = "docx-1",
                ),
            ),
        )
        assertFalse(AnthropicPayloadContract.containsNonEmptyContent(office))
    }

    @Test
    fun anthropicAcceptsPlainTextDocumentBlock() {
        val text = request().copy(
            imageParts = emptyList(),
            inlineDataParts = listOf(
                ExecutionRequest.InlineDataPart(
                    mimeType = "text/plain",
                    base64Data = "SGVsbG8=",
                    fileName = "notes.txt",
                    attachmentId = "text-1",
                ),
            ),
        )
        val body = AnthropicPayloadContract.buildRequestBody(text, "claude-sonnet-4-5")
        assertTrue(AnthropicPayloadContract.containsNonEmptyContent(text))
        assertTrue(body.contains("\"type\":\"text\""))
        assertTrue(body.contains("\"media_type\":\"text/plain\""))
        assertTrue(body.contains("\"data\":\"Hello\""))
    }

    @Test
    fun allNativeContractsRejectMalformedBase64() {
        val malformed = request().copy(
            imageParts = listOf(ExecutionRequest.ImagePart("image/png", "%%%", "bad-image")),
            inlineDataParts = emptyList(),
        )
        assertFalse(OpenAIResponsesPayloadContract.containsNonEmptyContent(malformed))
        assertFalse(AnthropicPayloadContract.containsNonEmptyContent(malformed))
    }

    @Test
    fun openAiResponsesUsesInputFileForNonImageImagePartWithoutDroppingMime() {
        val documentInImageSlot = request().copy(
            imageParts = listOf(
                ExecutionRequest.ImagePart(
                    "text/csv",
                    "YSxiCg==",
                    "csv-1",
                ),
            ),
            inlineDataParts = emptyList(),
        )
        val body = OpenAIResponsesPayloadContract.buildRequestBody(documentInImageSlot, "gpt-4.1")
        assertTrue(body.contains("\"type\":\"input_file\""))
        assertTrue(body.contains("data:text/csv;base64,YSxiCg=="))
    }

    @Test
    fun nativePayloadsCarryFinalResponseSchemaSeparatelyFromToolSchemas() {
        val structured = request().copy(
            structuredOutput = ExecutionRequest.StructuredOutputSpec(
                name = "attachment_summary",
                schemaJson = "{\"type\":\"object\",\"properties\":{\"summary\":{\"type\":\"string\"}},\"required\":[\"summary\"],\"additionalProperties\":false}",
            ),
        )
        val openAi = OpenAIResponsesPayloadContract.buildRequestBody(structured, "gpt-4.1")
        val anthropic = AnthropicPayloadContract.buildRequestBody(structured, "claude-sonnet-4-5")

        assertTrue(openAi.contains("\"text\":{\"format\":{\"type\":\"json_schema\""))
        assertTrue(anthropic.contains("\"output_config\":{\"format\":{\"type\":\"json_schema\""))
        assertTrue(openAi.contains("attachment_summary"))
        assertTrue(anthropic.contains("attachment_summary"))
    }

    @Test
    fun nativeProvidersAcceptAttachmentOnlyTurns() {
        val attachmentOnly = ExecutionRequest(
            prompt = "",
            imageParts = listOf(ExecutionRequest.ImagePart("image/png", "aW1hZ2U=", "image-1")),
        )
        assertTrue(attachmentOnly.hasSendableContent())
        assertTrue(OpenAIResponsesPayloadContract.containsNonEmptyContent(attachmentOnly))
        assertTrue(AnthropicPayloadContract.containsNonEmptyContent(attachmentOnly))
        assertTrue(OpenAIResponsesPayloadContract.buildRequestBody(attachmentOnly, "gpt-4.1").contains("input_image"))
        assertTrue(AnthropicPayloadContract.buildRequestBody(attachmentOnly, "claude-sonnet-4-5").contains("\"type\":\"image\""))
    }

    @Test
    fun nativeProviderContractsRejectNoTextAndNoParts() {
        val empty = ExecutionRequest(prompt = "")
        assertFalse(empty.hasSendableContent())
        assertFalse(OpenAIResponsesPayloadContract.containsNonEmptyContent(empty))
        assertFalse(AnthropicPayloadContract.containsNonEmptyContent(empty))
    }
}
