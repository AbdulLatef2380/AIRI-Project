package com.airi.assistant.ui.components

import com.airi.assistant.agent.loop.tool.AgentFileCard
import com.airi.assistant.domain.ChatAttachment
import com.airi.assistant.execution.AttachmentDeliveryEvidence
import com.airi.assistant.execution.AttachmentDeliveryStage
import com.airi.assistant.execution.AttachmentDeliveryStatus
import com.airi.assistant.execution.AttachmentTransport
import com.airi.assistant.ui.text.AssistantToolOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals("/data/user/0/com.airi/files/voice.mp3", item.previewData)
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
        assertEquals("/data/user/0/com.airi/files/attachments/clip.mp4", item.previewData)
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
}
