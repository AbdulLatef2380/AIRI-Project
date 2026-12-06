package com.airi.assistant.ui.components

import com.airi.assistant.agent.loop.tool.AgentFileCard
import com.airi.assistant.domain.ChatAttachment
import com.airi.assistant.execution.AttachmentDeliveryEvidence
import com.airi.assistant.execution.AttachmentDeliveryStage
import com.airi.assistant.execution.AttachmentDeliveryStatus
import com.airi.assistant.execution.AttachmentTransport
import com.airi.assistant.ui.text.AssistantToolOutput
import com.airi.assistant.ui.text.distinctAssistantToolOutputs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentPresentationAdaptersTest {
    @Test
    fun chatAudioWithPrivatePathExposesLazyPlaybackCapability() {
        val item = ChatAttachment(
            kind = ChatAttachment.Kind.FILE,
            displayName = "voice.mp3",
            mimeType = "audio/mpeg",
            persistedPath = "/data/user/0/com.airi/files/voice.mp3",
        ).toAttachmentPresentationItem()
        assertEquals(AttachmentPresentationKind.AUDIO, item.kind)
        assertTrue(item.capabilities.play)
        assertEquals(AttachmentPreviewData.FilePath("/data/user/0/com.airi/files/voice.mp3"), item.previewData)
    }

    @Test
    fun chatVideoWithPersistedPathProjectsPosterSourceAndRealPlaybackCapability() {
        val item = ChatAttachment(
            kind = ChatAttachment.Kind.FILE,
            displayName = "clip.mp4",
            mimeType = "video/mp4",
            persistedPath = "/data/user/0/com.airi/files/attachments/clip.mp4",
        ).toAttachmentPresentationItem()

        assertEquals(AttachmentPresentationKind.VIDEO, item.kind)
        assertEquals(AttachmentPreviewData.FilePath("/data/user/0/com.airi/files/attachments/clip.mp4"), item.previewData)
        assertTrue(item.capabilities.play)
    }

    @Test
    fun agentFileProjectionPreservesActionsAndStableIdentity() {
        val item = AgentFileCard("report.json", 2048, AgentFileCard.Kind.DATA).toAttachmentPresentationItem()
        assertEquals("agent-file:report.json", item.id)
        assertEquals("application/json", item.mimeType)
        assertEquals(AttachmentPresentationKind.FILE, item.kind)
        assertEquals("json", item.extension)
        assertEquals(AttachmentProcessingState.READY, item.processingState)
        assertEquals("agent-file", item.sourceReference?.owner)
        assertTrue(item.capabilities.open)
        assertTrue(item.capabilities.download)
        assertTrue(item.capabilities.share)
    }

    @Test
    fun toolProjectionDoesNotClaimUnsupportedActions() {
        val item = toolOutputAttachmentPresentation(
            id = "connector-1",
            displayName = "result.pdf",
            mimeType = "application/pdf",
        )
        assertEquals(AttachmentPresentationKind.DOCUMENT, item.kind)
        assertFalse(item.capabilities.open)
        assertFalse(item.capabilities.download)
        assertFalse(item.capabilities.share)
    }

    @Test
    fun actualAssistantToolOutputProjectsAsMetadataOnlyText() {
        val item = AssistantToolOutput(
            id = "tool-42-search",
            toolName = "connector_drive_search",
            step = 2,
            text = "Found 3 matching documents",
        ).toAttachmentPresentationItem()

        assertEquals("tool:tool-42-search", item.id)
        assertEquals("connector_drive_search", item.displayName)
        assertEquals("text/plain", item.mimeType)
        assertEquals(AttachmentPresentationKind.TEXT, item.kind)
        assertFalse(item.capabilities.open)
        assertFalse(item.capabilities.download)
        assertFalse(item.capabilities.share)
    }

    @Test
    fun importedManifestProjectsMissingMetadataWithoutInventingFileActions() {
        val item = attachmentManifestPresentationItems(
            """[{"uid":"u-1","file_name":"clip.mp4","display_name":"clip.mp4","mime_type":"video/mp4","size_bytes":1024,"kind":"VIDEO"}]""",
        ).single()

        assertEquals("manifest:u-1:0", item.id)
        assertEquals(AttachmentPresentationKind.VIDEO, item.kind)
        assertEquals(AttachmentPresentationStatus.MISSING, item.status)
        assertEquals(AttachmentProcessingState.MISSING, item.processingState)
        assertEquals(AttachmentPreviewPolicy.METADATA_ONLY, item.previewPolicy)
        assertFalse(item.capabilities.open)
        assertFalse(item.capabilities.play)
        assertFalse(item.capabilities.download)
        assertFalse(item.capabilities.share)
    }

    @Test
    fun legacyPreviewEnrichesManifestImageAndIsConsumedInsteadOfRenderingADuplicate() {
        val manifestImage = attachmentManifestPresentationItems(
            """[{"uid":"image-1","file_name":"130972.jpg","display_name":"130972.jpg","mime_type":"image/jpeg","size_bytes":1024,"kind":"IMAGE"}]""",
        ).single()
        val legacyPreview = AttachmentPresentationItem(
            id = "legacy-image:content://private/image-1",
            displayName = "Image",
            mimeType = "image/*",
            kind = AttachmentPresentationKind.IMAGE,
            previewPolicy = AttachmentPreviewPolicy.THUMBNAIL,
            previewData = AttachmentPreviewData.FilePath("/private/attachments/130972.jpg"),
            capabilities = AttachmentPresentationCapabilities(open = true),
            sourceReference = AttachmentSourceReference("chat", "legacy-image:content://private/image-1", verified = true),
        )

        val merged = mergeLegacyImagePreviewIntoManifest(listOf(manifestImage), legacyPreview)

        assertTrue(merged.legacyPreviewConsumed)
        assertEquals(1, merged.items.size)
        val result = merged.items.single()
        assertEquals("130972.jpg", result.displayName)
        assertEquals("image/jpeg", result.mimeType)
        assertEquals(1024L, result.sizeBytes)
        assertEquals(AttachmentPreviewData.FilePath("/private/attachments/130972.jpg"), result.previewData)
        assertEquals(AttachmentPresentationState.READY, result.state)
        assertNull(result.subtitle)
        assertTrue(result.capabilities.open)
        assertEquals(legacyPreview.sourceReference, result.sourceReference)
    }

    @Test
    fun metadataOnlyImageWithoutLegacyPreviewRemainsMissingAndDoesNotInventOpenAccess() {
        val manifestImage = attachmentManifestPresentationItems(
            """[{"uid":"image-2","file_name":"scan.png","display_name":"scan.png","mime_type":"image/png","size_bytes":2048,"kind":"IMAGE"}]""",
        ).single()

        val merged = mergeLegacyImagePreviewIntoManifest(listOf(manifestImage), legacyImage = null)

        assertFalse(merged.legacyPreviewConsumed)
        assertEquals(listOf(manifestImage), merged.items)
        assertEquals(AttachmentPresentationStatus.MISSING, merged.items.single().status)
        assertFalse(merged.items.single().capabilities.open)
    }

    @Test
    fun evidenceProjectionContainsMetadataOnlyAndMapsRejectedState() {
        val item = AttachmentDeliveryEvidence(
            attachmentId = "uri-1",
            status = AttachmentDeliveryStatus.REJECTED_WITH_REASON,
            provider = null,
            transport = AttachmentTransport.UNSUPPORTED,
            stages = setOf(AttachmentDeliveryStage.EXECUTION_REQUEST_BUILT),
            payloadIncluded = false,
            bytesIncluded = 0,
            failureReason = "Unsupported MIME",
        ).toAttachmentPresentationItem()
        assertEquals("evidence:uri-1", item.id)
        assertEquals(AttachmentPresentationStatus.ERROR, item.status)
        assertEquals(AttachmentProcessingState.FAILED, item.processingState)
        assertEquals("Unsupported MIME", item.statusMessage)
        assertFalse(item.capabilities.open)
        assertFalse(item.capabilities.play)
    }

    @Test
    fun preparedEvidenceDoesNotClaimSuccessfulDelivery() {
        val item = AttachmentDeliveryEvidence(
            attachmentId = "uri-prepared",
            status = AttachmentDeliveryStatus.PREPARED_EXTRACTED_TEXT,
            provider = null,
            transport = AttachmentTransport.EXTRACTED_TEXT,
            stages = setOf(AttachmentDeliveryStage.EXECUTION_REQUEST_BUILT),
            payloadIncluded = true,
            extractedChars = 20,
        ).toAttachmentPresentationItem()
        assertEquals(AttachmentPresentationStatus.ERROR, item.status)
        assertFalse(item.capabilities.open)
    }

    @Test
    fun chatProjectionKeepsItsPresentationContextAndSelectsMediaTemplate() {
        val item = ChatAttachment(
            kind = ChatAttachment.Kind.IMAGE,
            displayName = "portrait.png",
            mimeType = "image/png",
        ).toAttachmentPresentationItem(context = AttachmentPresentationContext.MESSAGE)

        assertEquals(AttachmentPresentationContext.MESSAGE, item.context)
        assertEquals(AttachmentPresentationTemplate.MEDIA, item.template())
    }

    @Test
    fun sameSourceReferenceUsesOnePresentationItem() {
        val generated = AttachmentPresentationItem(
            id = "agent-file:report.json",
            displayName = "report.json",
            mimeType = "application/json",
            sizeBytes = 2048,
            context = AttachmentPresentationContext.ARTIFACT,
            sourceReference = AttachmentSourceReference("artifact", "artifact-1"),
        )
        val artifact = generated.copy(id = "artifact:artifact-1")

        assertEquals(1, deduplicateAttachmentPresentationItems(listOf(generated, artifact)).size)
    }

    @Test
    fun sameNameWithoutSharedIdentityRemainsTwoItems() {
        val first = AttachmentPresentationItem(
            id = "artifact:run-1",
            displayName = "report.json",
            mimeType = "application/json",
            sizeBytes = 2048,
            context = AttachmentPresentationContext.ARTIFACT,
            sourceReference = AttachmentSourceReference("artifact", "run-1"),
        )
        val second = first.copy(id = "artifact:run-2", sourceReference = AttachmentSourceReference("artifact", "run-2"))

        assertEquals(2, deduplicateAttachmentPresentationItems(listOf(first, second)).size)
    }

    @Test
    fun missingProjectionFallsBackToGenericTemplateWithoutCapabilities() {
        val item = AttachmentPresentationItem(
            id = "manifest:missing:0",
            displayName = "archive.zip",
            mimeType = "application/zip",
            state = AttachmentPresentationState.MISSING,
        )

        assertEquals(AttachmentPresentationTemplate.GENERIC, item.template())
        assertFalse(item.capabilities.open)
    }

    @Test
    fun genUiProjectionKeepsGenUiContextAndDoesNotInventOpenCapability() {
        val item = genUiMediaAttachmentPresentation(
            id = "image-1",
            displayName = "A generated image",
            mimeType = "image/png",
            previewData = AttachmentPreviewData.RemoteUrl("https://example.com/image.png"),
        )

        assertEquals(AttachmentPresentationContext.GENUI, item.context)
        assertEquals(AttachmentPresentationTemplate.MEDIA, item.template())
        assertFalse(item.capabilities.open)
    }

    @Test
    fun toolOutputDedupeKeepsLatestEvidenceForSameId() {
        val first = AssistantToolOutput("tool-1", "search", 1, "partial")
        val final = first.copy(text = "complete evidence")
        val other = AssistantToolOutput("tool-2", "search", 2, "independent evidence")

        assertEquals(
            listOf(final, other),
            distinctAssistantToolOutputs(listOf(first, final, other)),
        )
    }
}
