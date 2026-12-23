package com.airi.assistant.attachments

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.airi.assistant.agent.durable.DurableTaskManager
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.loop.AgentLoopTaskRuntime
import com.airi.assistant.memory.AiriDatabase
import com.airi.assistant.workspace.ArtifactManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ArtifactTaskLinkE2ETest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun generatedDocumentIsLinkedSettledAndSurvivesRestore() = runBlocking {
        val tasks = DurableTaskManager(context)
        assertTrue(tasks.awaitPersistenceReady())
        val dao = AiriDatabase.getDatabase(context).artifactDao()
        val artifacts = ArtifactManager(context, dao, tasks)
        val sessionId = "session-${UUID.randomUUID()}"
        val messageId = System.currentTimeMillis()
        // The task belongs to a user project, the artifact workspace to the chat session.
        val execution = requireNotNull(
            AgentLoopTaskRuntime(tasks, projectId = "project-e2e", sourceSessionId = sessionId, sourceMessageId = messageId)
                .createFor("generate_document"),
        )

        val output = DefaultArtifactGenerationRuntime(context, artifacts).generate(
            ArtifactGenerationRequest(
                toolName = "generate_document", sessionId = sessionId,
                args = mapOf("content" to "# Report", "filename" to "report.md"),
                runId = "exec-1", taskId = execution.taskId, stepId = execution.stepId, taskRunId = execution.runId,
            ),
        )

        assertTrue(output.artifactId in requireNotNull(tasks.getTask(execution.taskId)).artifactIds)
        tasks.settleArtifactToolTasks(messageId)
        assertEquals(DurableTaskStatus.COMPLETED, tasks.getTask(execution.taskId)?.status)

        val restored = ArtifactManager(context, dao, tasks).also { it.loadPersistedArtifacts() }
        val artifact = requireNotNull(restored.getArtifact(output.artifactId))
        assertEquals(execution.taskId, artifact.taskId)
        assertEquals(execution.runId, artifact.runId)
        assertEquals(execution.stepId, artifact.stepId)
        assertEquals("exec-1", artifact.sourceExecutionId)
        assertTrue(restored.verifyArtifact(artifact.id))
        artifacts.deleteArtifact(artifact.id)
        tasks.close()
    }
}
