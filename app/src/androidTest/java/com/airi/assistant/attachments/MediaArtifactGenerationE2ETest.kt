package com.airi.assistant.attachments

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.airi.assistant.workspace.ArtifactManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MediaArtifactGenerationE2ETest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun fakeProviderProducesValidatedPersistedAndVerifiedImageArtifact() = runBlocking {
        val projectId = "image-e2e-${UUID.randomUUID()}"
        val png = ByteArrayOutputStream().use { output ->
            val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            try {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            } finally {
                bitmap.recycle()
            }
            output.toByteArray()
        }
        val provider = object : ImageGenerationProvider {
            override val providerId: String = "fake-image-provider"
            override suspend fun generate(prompt: String, width: Int, height: Int): GeneratedImagePayload {
                assertEquals("a test image", prompt)
                assertEquals(512, width)
                assertEquals(512, height)
                return GeneratedImagePayload(png, "image/png")
            }
        }
        val manager = ArtifactManager(context)
        val service = MediaArtifactService(context, manager, provider)

        val link = service.generateImageFromPrompt(
            sessionId = projectId,
            prompt = "a test image",
            width = 512,
            height = 512,
            outputName = "generated.png",
        )
        val artifact = manager.getArtifactForProject(link.artifactId, projectId)

        assertTrue(artifact != null)
        assertEquals("generated.png", artifact?.name)
        assertEquals("image/png", artifact?.mimeType)
        assertEquals("png", artifact?.physicalExtension)
        assertEquals(link.sha256, artifact?.contentHash)
        assertEquals("fake-image-provider", artifact?.provenanceSummary?.substringAfter("provider=")?.substringBefore(';'))
        assertTrue(manager.verifyArtifact(link.artifactId))
        manager.deleteArtifact(link.artifactId)
    }
}
