package com.airi.assistant.ui.components

import com.airi.assistant.agent.loop.tool.AgentFileCard
import com.airi.assistant.domain.ChatAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentPresentationPolicyTest {
    @Test
    fun policySelectsMediaAudioDocumentCodeAndGenericTemplates() {
        val image = ChatAttachment(
            kind = ChatAttachment.Kind.FILE,
            displayName = "photo.png",
            mimeType = "image/png",
        ).toAttachmentPresentationItem()
        assertEquals(AttachmentPresentationTemplate.MEDIA, AttachmentPresentationPolicy.templateFor(image, AttachmentPresentationContext.MESSAGE))
        assertEquals(AttachmentPreviewPolicy.THUMBNAIL, image.previewPolicy)

        val audio = ChatAttachment(
            kind = ChatAttachment.Kind.FILE,
            displayName = "voice.mp3",
            mimeType = "audio/mpeg",
        ).toAttachmentPresentationItem()
        assertEquals(AttachmentPresentationTemplate.AUDIO, AttachmentPresentationPolicy.templateFor(audio, AttachmentPresentationContext.COMPOSER))

        val pdf = ChatAttachment(
            kind = ChatAttachment.Kind.FILE,
            displayName = "manual.pdf",
            mimeType = "application/pdf",
        ).toAttachmentPresentationItem()
        assertEquals(AttachmentPresentationTemplate.DOCUMENT, AttachmentPresentationPolicy.templateFor(pdf, AttachmentPresentationContext.MESSAGE))
        assertEquals(AttachmentPreviewPolicy.FIRST_PAGE, pdf.previewPolicy)

        val code = AgentFileCard("Main.kt", 32, AgentFileCard.Kind.TEXT).toAttachmentPresentationItem()
        assertEquals("kotlin", code.codeLanguage)
        assertEquals(AttachmentPresentationTemplate.CODE_PREVIEW, AttachmentPresentationPolicy.templateFor(code, AttachmentPresentationContext.WORKSPACE))
    }

    @Test
    fun missingProjectionHasNoActionsOrFakeSource() {
        val item = AttachmentPresentationItem(
            id = "missing",
            displayName = "unknown.bin",
            processingState = AttachmentProcessingState.MISSING,
            status = AttachmentPresentationStatus.MISSING,
        )
        assertEquals(AttachmentProcessingState.MISSING, AttachmentPresentationPolicy.effectiveState(item))
        assertNull(item.sourceReference)
        assertFalse(item.capabilities.open)
        assertFalse(item.capabilities.download)
        assertFalse(item.capabilities.share)
    }

    @Test
    fun largeProcessingItemUsesProgressTemplateWithoutGrantingActions() {
        val item = AttachmentPresentationItem(
            id = "large",
            displayName = "archive.zip",
            sizeBytes = 12L * 1024L * 1024L,
            processingState = AttachmentProcessingState.UPLOADING,
            status = AttachmentPresentationStatus.LOADING,
        )
        assertEquals(AttachmentPresentationTemplate.LARGE_FILE_PROGRESS, AttachmentPresentationPolicy.templateFor(item, AttachmentPresentationContext.COMPOSER))
        assertFalse(item.capabilities.open)
    }

    @Test
    fun chatProjectionUsesSelectedMetadataAndOnlyRealMediaPlaybackSource() {
        val item = ChatAttachment(
            kind = ChatAttachment.Kind.FILE,
            displayName = "voice.mp3",
            mimeType = "audio/mpeg",
        ).toAttachmentPresentationItem()
        assertEquals("mp3", item.extension)
        assertEquals(AttachmentProcessingState.READY, item.processingState)
        assertEquals(AttachmentPreviewPolicy.METADATA_ONLY, item.previewPolicy)
        assertFalse(item.capabilities.play)
        assertTrue(item.sourceReference == null)
    }
}
