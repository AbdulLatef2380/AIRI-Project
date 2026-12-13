package com.airi.assistant.ui.generative

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.airi.assistant.workspace.ArtifactManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GenUiArtifactWorkspaceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun missingArtifactIsUnavailableBeforeAnyFileIsOpened() = runBlocking {
        val manager = ArtifactManager(context)
        val result = GenUiArtifactWorkspace.data(
            manager,
            projectId = "genui-missing-${System.nanoTime()}",
            artifactId = "missing-artifact",
            format = "csv",
        )
        assertTrue(result is GenUiArtifactWorkspaceResult.Unavailable)
    }

    @Test
    fun loadsBoundedDataAndDiffOnlyFromVerifiedArtifactsOwnedByProject() = runBlocking {
        val manager = ArtifactManager(context)
        val project = "genui-test-${System.nanoTime()}"
        try {
            val before = manager.createArtifact(project, "before.txt", ArtifactManager.ArtifactType.TEXT, "alpha\nkeep", physicalExtension = "txt")
            val after = manager.createArtifact(project, "after.txt", ArtifactManager.ArtifactType.TEXT, "beta\nkeep", physicalExtension = "txt")
            val csv = manager.createArtifact(project, "data.csv", ArtifactManager.ArtifactType.TEXT, "name,value\nA,3", physicalExtension = "csv")
            val diff = GenUiArtifactWorkspace.diff(manager, project, before.id, after.id) as GenUiArtifactWorkspaceResult.Diff
            assertTrue(diff.rows.any { it.marker == "−" && it.text == "alpha" })
            assertTrue(diff.rows.any { it.marker == "+" && it.text == "beta" })
            val data = GenUiArtifactWorkspace.data(manager, project, csv.id, "csv") as GenUiArtifactWorkspaceResult.Data
            assertEquals(listOf("name", "value"), data.headers)
            assertEquals(listOf("A", "3"), data.rows.single())
            assertTrue(GenUiArtifactWorkspace.diff(manager, "another-project", before.id, after.id) is GenUiArtifactWorkspaceResult.Unavailable)

            File(after.filePath).writeText("tampered")
            assertTrue(manager.readVerifiedTextForProject(after.id, project) == null)
        } finally {
            manager.deleteSession(project)
        }
    }

    @Test
    fun refusesOversizedTextRatherThanDecodingIt() = runBlocking {
        val manager = ArtifactManager(context)
        val project = "genui-large-${System.nanoTime()}"
        try {
            val createStartedAt = SystemClock.elapsedRealtime()
            Log.i(TAG, "oversized_artifact stage=create_started")
            val large = manager.createArtifact(
                project, "large.csv", ArtifactManager.ArtifactType.TEXT,
                "x".repeat(ArtifactManager.MAX_GENUI_TEXT_PREVIEW_BYTES + 1), physicalExtension = "csv",
            )
            Log.i(TAG, "oversized_artifact stage=create_completed elapsed_ms=${SystemClock.elapsedRealtime() - createStartedAt}")
            Log.i(TAG, "oversized_artifact stage=verified_read_started")
            assertTrue(manager.readVerifiedTextForProject(large.id, project) == null)
            Log.i(TAG, "oversized_artifact stage=verified_read_completed")
        } finally {
            Log.i(TAG, "oversized_artifact stage=cleanup_started")
            manager.deleteSession(project)
            Log.i(TAG, "oversized_artifact stage=cleanup_completed")
        }
        Unit
    }

    @Test
    fun verifiesBinaryArtifactIntegrityBeforePreviewUriCanBeUsed() = runBlocking {
        val manager = ArtifactManager(context)
        val project = "genui-binary-${System.nanoTime()}"
        val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        try {
            val image = manager.createBinaryArtifact(
                project, "image.png", ArtifactManager.ArtifactType.IMAGE,
                pngSignature, "image/png",
            )
            assertTrue(manager.verifyArtifact(image.id))
            assertTrue(manager.downloadUriForProject(image.id, "another-project") == null)
            File(image.filePath).writeBytes(byteArrayOf(4, 3, 2, 1))
            assertTrue(!manager.verifyArtifact(image.id))
        } finally {
            manager.deleteSession(project)
        }
    }

    @Test
    fun rejectsBinaryArtifactWithUnexpectedMimeOrContentSignature() = runBlocking {
        val manager = ArtifactManager(context)
        val project = "genui-mime-${System.nanoTime()}"
        val pngSignature = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        try {
            val mismatchedMime = runCatching {
                manager.createBinaryArtifact(
                    project, "image.png", ArtifactManager.ArtifactType.IMAGE,
                    pngSignature, "application/pdf",
                )
            }
            assertTrue(mismatchedMime.isFailure)

            val mismatchedSignature = runCatching {
                manager.createBinaryArtifact(
                    project, "image.png", ArtifactManager.ArtifactType.IMAGE,
                    byteArrayOf(1, 2, 3, 4), "image/png",
                )
            }
            assertTrue(mismatchedSignature.isFailure)
        } finally {
            manager.deleteSession(project)
        }
    }

    private companion object {
        const val TAG = "GenUiArtifactWorkspaceTest"
    }
}
