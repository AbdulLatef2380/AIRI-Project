package com.airi.assistant.execution.privacy

import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceExport
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.ui.generative.GenerativeUiAction
import com.airi.assistant.ui.generative.GenerativeUiCompiler
import com.airi.assistant.ui.generative.GenerativeUiCompileResult
import com.airi.assistant.ui.generative.GenUiDocumentStore
import com.airi.assistant.ui.generative.GenUiActionDefinition
import com.airi.assistant.ui.generative.GenUiArtifactReference
import com.airi.assistant.ui.generative.GenUiDocument
import com.airi.assistant.ui.generative.GenUiValidationStatus
import com.airi.assistant.workspace.ArtifactProvenance
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression coverage for phase 7.6 boundaries using production policy entry points. */
class Phase76PrivacyBoundaryRegressionTest {

    @Test
    fun eventFieldAndPreviewRedactionRemoveApiKeysAccessTokensAndPasswords() {
        val apiKey = "AIza1234567890abcdefghijklmn"
        val accessToken = "access-value-DO-NOT-LEAK"
        val password = "correct-horse-do-not-leak"

        val eventPayload = PrivacyGuard.redactMap(
            mapOf(
                "summary" to "provider configured with api_key=$apiKey",
                "detail" to "access_token=$accessToken",
                "output" to "password=$password",
            )
        ).values.joinToString("\n")
        val preview = PrivacyGuard.redactForStorage(
            "Authorization: Bearer $accessToken password=$password api_key=$apiKey",
            maximumChars = 512,
        )

        listOf(apiKey, accessToken, password).forEach { secret ->
            assertFalse("event payload retained a credential", eventPayload.contains(secret))
            assertFalse("preview retained a credential", preview.contains(secret))
        }
    }

    @Test
    fun sensitiveTraceExportOmitsRawEventTextAndParameterValues() {
        val apiKey = "AIza1234567890abcdefghijklmn"
        val password = "export-password-do-not-leak"
        val token = "export-access-token-do-not-leak"
        val json = ExecutionTraceExport.toJson(
            events = listOf(
                ExecutionTraceEvent(
                    executionId = "export-private-run",
                    sequence = 1,
                    timestampMs = 10,
                    kind = ExecutionTraceKind.TOOL_COMPLETED,
                    summary = "api_key=$apiKey password=$password access_token=$token",
                    detail = "private user supplied text",
                    inputParams = mapOf("credential" to "$password $token $apiKey"),
                )
            ),
            metadata = mapOf("authorization" to "Bearer $token", "model" to "local-model"),
            exportedAtMs = 10,
        )

        listOf(apiKey, password, token, "private user supplied text", "export-private-run").forEach {
            assertFalse("sensitive value escaped in trace export", json.contains(it))
        }
        assertTrue(json.contains("inputParamKeys"))
        assertFalse(json.contains("inputParams\""))
    }

    @Test
    fun artifactProvenanceCannotBeReassignedAcrossProjectTaskRunOrStep() {
        val provenance = ArtifactProvenance(
            projectId = "project-current",
            taskId = "task-current",
            runId = "run-current",
            stepId = "step-current",
            toolId = "file_writer",
            summary = "Generated report",
        )

        assertTrue(provenance.isWellFormed())
        assertTrue(provenance.isOwnedBy("project-current", "task-current", "run-current", "step-current"))
        assertFalse(provenance.isOwnedBy("another-project", "task-current", "run-current", "step-current"))
        assertFalse(provenance.isOwnedBy("project-current", "another-task", "run-current", "step-current"))
        assertFalse(provenance.isOwnedBy("project-current", "task-current", "old-run", "step-current"))
        assertFalse(provenance.isOwnedBy("project-current", "task-current", "run-current", "other-step"))
    }

    @Test
    fun generatedUiRejectsRawCodeUnknownActionsAndRebuiltUnknownCallbacks() {
        val rawCode = """```airi-ui
            {"version":1,"title":"Unsafe","blocks":[{"type":"raw_code","id":"x","code":"alert(1)"}]}
            ```""".trimIndent()
        assertTrue(GenerativeUiCompiler.compileDetailed(rawCode) is GenerativeUiCompileResult.Rejected)

        val source = """```airi-ui
            {"version":1,"blocks":[{"type":"actions","id":"menu","options":[{"id":"known","label":"Known","prompt":"review"}]}]}
            ```""".trimIndent()
        assertTrue(GenerativeUiCompiler.rebuildAction(source, GenerativeUiAction(id = "unregistered")) == null)
        val rebuilt = GenerativeUiCompiler.rebuildAction(source, GenerativeUiAction(id = "known"))
        assertTrue(rebuilt != null)
        assertTrue(rebuilt!!.fields["prompt"] == "review")
    }

    @Test
    fun persistedGenUiDocumentRejectsAnActionDefinitionNotBoundToAComponent() {
        val root = Files.createTempDirectory("phase76-genui").toFile()
        val store = GenUiDocumentStore(root)
        val document = GenUiDocument(
            documentId = "doc-current",
            schemaVersion = 1,
            rendererVersion = "renderer-current",
            taskId = "task-current",
            taskRunId = "run-current",
            messageId = 7,
            componentTree = """{"version":1,"title":"Safe","blocks":[{"type":"stat","id":"metric","value":"3"}]}""",
            actionDefinitions = listOf(GenUiActionDefinition("execute", "not-a-component", "local.inspect")),
            artifactReferences = listOf(GenUiArtifactReference("artifact-current", "project-current", "a".repeat(64))),
            validationStatus = GenUiValidationStatus.VALID,
            createdAt = 100,
        )

        assertFalse(store.save(document))
    }
}
