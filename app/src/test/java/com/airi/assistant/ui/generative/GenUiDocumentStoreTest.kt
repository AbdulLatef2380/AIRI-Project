package com.airi.assistant.ui.generative

import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenUiDocumentStoreTest {
    private val tree = "{\"version\":1,\"title\":\"Summary\",\"blocks\":[{\"type\":\"stat\",\"id\":\"total\",\"value\":\"4\"}]}"

    private fun document(status: GenUiValidationStatus = GenUiValidationStatus.VALID) = GenUiDocument(
        documentId = "doc-1",
        schemaVersion = 1,
        rendererVersion = "renderer-1",
        taskId = "task-1",
        taskRunId = "run-1",
        messageId = 42,
        componentTree = tree,
        actionDefinitions = listOf(GenUiActionDefinition("inspect", "total", "local.inspect")),
        artifactReferences = listOf(GenUiArtifactReference("artifact-1", "project-1", "a".repeat(64))),
        validationStatus = status,
        createdAt = 100L,
    )

    @Test
    fun validDocumentRoundTripsAndRecompilesThroughStrictCompiler() {
        val root = Files.createTempDirectory("genui-store").toFile()
        val store = GenUiDocumentStore(root)
        assertTrue(store.save(document()))

        val loaded = store.load("task-1", "doc-1")
        assertNotNull(loaded)
        assertEquals("project-1", loaded!!.artifactReferences.single().projectId)
        assertTrue(loaded.compileForRender() is GenerativeUiCompileResult.Accepted)
    }

    @Test
    fun invalidStatusAndUnknownActionElementAreRejected() {
        val root = Files.createTempDirectory("genui-store-invalid").toFile()
        val store = GenUiDocumentStore(root)
        assertFalse(store.save(document(GenUiValidationStatus.UNVALIDATED)))
        val unknown = document().copy(actionDefinitions = listOf(GenUiActionDefinition("inspect", "missing", "local.inspect")))
        assertFalse(store.save(unknown))
    }

    @Test
    fun tamperedStoredDocumentIsNotLoaded() {
        val root = Files.createTempDirectory("genui-store-tamper").toFile()
        val store = GenUiDocumentStore(root)
        assertTrue(store.save(document()))
        val file = root.resolve("task-1/doc-1.json")
        val stored = JSONObject(file.readText())
        val tamperedDocument = stored.getJSONObject("document")
        tamperedDocument.put(
            "componentTree",
            tamperedDocument.getString("componentTree").replace("\"type\":\"stat\"", "\"type\":\"raw_code\""),
        )
        stored.put("document", tamperedDocument)
        file.writeText(stored.toString())
        assertFalse(store.load("task-1", "doc-1") != null)
    }

    @Test
    fun factoryExtractsOnlyStrictComponentTree() {
        val built = GenUiDocumentFactory.fromResponse(
            response = "before\n```airi-ui\n$tree\n```\nafter",
            documentId = "doc-2",
            taskId = "task-1",
            taskRunId = "run-1",
            messageId = 43,
            rendererVersion = "renderer-1",
        )
        assertNotNull(built)
        assertEquals(tree, built!!.componentTree)
        assertTrue(built.compileForRender() is GenerativeUiCompileResult.Accepted)
    }
}
