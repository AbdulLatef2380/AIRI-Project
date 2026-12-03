package com.airi.assistant.ui.components

import com.airi.assistant.agent.loop.tool.AgentFileCard
import com.airi.assistant.domain.ChatAttachment
import com.airi.assistant.execution.AttachmentDeliveryEvidence
import com.airi.assistant.execution.AttachmentDeliveryStage
import com.airi.assistant.execution.AttachmentDeliveryStatus
import com.airi.assistant.execution.AttachmentTransport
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
    fun agentFileProjectionPreservesActionsAndStableIdentity() {
        val item = AgentFileCard("report.json", 2048, AgentFileCard.Kind.DATA).toAttachmentPresentationItem()
        assertEquals("agent-file:report.json", item.id)
        assertEquals("application/json", item.mimeType)
        assertEquals(AttachmentPresentationKind.FILE, item.kind)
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
        assertEquals("Unsupported MIME", item.statusMessage)
        assertFalse(item.capabilities.open)
        assertFalse(item.capabilities.play)
    }
}
