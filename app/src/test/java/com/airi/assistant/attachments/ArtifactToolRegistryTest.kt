package com.airi.assistant.attachments

import com.airi.assistant.agent.loop.AgentLoopTaskRuntime
import com.airi.assistant.agent.loop.tool.BuiltinTools
import com.airi.assistant.security.ScopedPermissionRegistry
import com.airi.assistant.security.ToolPermissionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P3: the artifact tool list has one definition, and nothing can drift away from it unnoticed. */
class ArtifactToolRegistryTest {
    /** Legacy dispatch names that route to the same generator as a schema-backed tool. */
    private val aliasesWithoutSchema = setOf("generate_image", "generate_audio", "generate_video")

    @Test fun categoriesPartitionTheCompleteList() {
        val union = ArtifactToolRegistry.DOCUMENT_TOOLS + ArtifactToolRegistry.PRESENTATION_TOOLS +
            ArtifactToolRegistry.SOURCE_PROJECT_TOOLS + ArtifactToolRegistry.ARCHIVE_TOOLS +
            ArtifactToolRegistry.PROMPT_MEDIA_TOOLS + ArtifactToolRegistry.PROCESS_MEDIA_TOOLS
        assertEquals(union, ArtifactToolRegistry.ALL)
        assertEquals(17, ArtifactToolRegistry.ALL.size)
    }

    @Test fun taskRuntimeUsesTheRegistry() {
        assertEquals(ArtifactToolRegistry.ALL, AgentLoopTaskRuntime.ARTIFACT_TOOLS)
        assertTrue(AgentLoopTaskRuntime.ARTIFACT_TOOLS.all { it in AgentLoopTaskRuntime.DURABLE_TOOLS })
    }

    @Test fun everyRegisteredToolHasASchemaUnlessItIsAKnownAlias() {
        val schemaNames = BuiltinTools.ALL.map { it.name }.toSet()
        val missing = ArtifactToolRegistry.ALL.filter { it !in schemaNames && it !in aliasesWithoutSchema }
        assertTrue("artifact tools without a schema: $missing", missing.isEmpty())
    }

    @Test fun everyRegisteredToolIsGatedAsAFileWrite() {
        ArtifactToolRegistry.ALL.forEach { name ->
            assertEquals(name, ScopedPermissionRegistry.AgentPermission.WRITE_FILES, ToolPermissionPolicy.permissionFor(name))
        }
    }

    @Test fun theRuntimeRouterHandlesEveryRegisteredTool() {
        val source = runtimeSource()
        val unrouted = ArtifactToolRegistry.ALL.filter { "\"$it\"" !in source }
        assertTrue("tools without a branch in ArtifactGenerationRuntime: $unrouted", unrouted.isEmpty())
    }

    @Test fun theDispatcherNoLongerKeepsItsOwnGeneratorTable() {
        val dispatcher = sourceFile("agent/loop/tool/ToolDispatcher.kt")
        assertTrue(dispatcher.contains("in com.airi.assistant.attachments.ArtifactToolRegistry.ALL ->"))
        assertTrue(!dispatcher.contains("GeneratedArtifactService(manager)"))
        assertTrue(!dispatcher.contains("MediaArtifactService(context, manager)"))
    }

    private fun runtimeSource() = sourceFile("attachments/ArtifactGenerationRuntime.kt")

    private fun sourceFile(relative: String): String {
        val candidates = listOf("src/main/java/com/airi/assistant/$relative", "app/src/main/java/com/airi/assistant/$relative")
        val file = candidates.map(::File).firstOrNull { it.isFile } ?: error("source not found: $relative")
        return file.readText()
    }
}
