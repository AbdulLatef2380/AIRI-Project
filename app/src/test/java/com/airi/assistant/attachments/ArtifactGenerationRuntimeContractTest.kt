package com.airi.assistant.attachments

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtifactGenerationRuntimeContractTest {
    @Test
    fun diskVerificationDoesNotClaimShareabilityWithoutDownloadUri() {
        val output = ArtifactGenerationOutput(
            artifactId = "artifact-1",
            fileName = "report.pdf",
            mimeType = "application/pdf",
            size = 128,
            sha256 = "hash",
            previewUri = "airi://artifact/artifact-1",
            downloadUri = null,
            provenance = "local",
            runId = "run-1",
            traceId = "trace-1",
            verified = true,
            deliveryState = ArtifactGenerationOutput.DeliveryState.OPENABLE_ONLY,
        )

        val json = output.structured()
        assertTrue(json.contains("\"verified\":true"))
        assertTrue(json.contains("\"deliveryState\":\"openable_only\""))
        assertFalse(json.contains("\"shareState\":\"available\""))
    }

    @Test
    fun downloadableArtifactUsesOpenAndShareableDeliveryState() {
        val output = ArtifactGenerationOutput(
            artifactId = "artifact-2",
            fileName = "image.png",
            mimeType = "image/png",
            size = 256,
            sha256 = "hash",
            previewUri = "airi://artifact/artifact-2",
            downloadUri = "content://airi/artifact-2",
            provenance = "media",
            runId = "run-2",
            traceId = "trace-2",
            verified = true,
            deliveryState = ArtifactGenerationOutput.DeliveryState.OPEN_AND_SHAREABLE,
        )

        assertTrue(output.structured().contains("open_and_shareable"))
    }
}
