package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenUiRendererCompatibilityTest {
    private fun document(renderer: String, schema: Int = 1) = GenUiDocument(
        documentId = "doc-1",
        schemaVersion = schema,
        rendererVersion = renderer,
        taskId = "task-1",
        taskRunId = "run-1",
        messageId = 1L,
        componentTree = "{\"version\":1,\"blocks\":[{\"type\":\"stat\",\"id\":\"s\",\"value\":\"1\"}]}",
        validationStatus = GenUiValidationStatus.VALID,
        createdAt = 1L,
    )

    @Test
    fun currentAndKnownLegacyRendererVersionsRemainRenderable() {
        assertTrue(GenUiRendererCompatibility.check(document(GenUiRendererCompatibility.CURRENT_RENDERER_VERSION)) is GenUiRendererCompatibility.Result.Compatible)
        assertTrue(GenUiRendererCompatibility.check(document("renderer-1")) is GenUiRendererCompatibility.Result.Compatible)
    }

    @Test
    fun unknownRendererUsesSafeFallback() {
        val result = document("renderer-v99").compileForRender()
        assertEquals(GenerativeUiRejectReason.UNSUPPORTED_RENDERER, (result as GenerativeUiCompileResult.Rejected).reason)
    }
}
