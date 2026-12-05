package com.airi.assistant.ui.components

/**
 * Pure presentation decision. It only consumes projection metadata and never reads bytes,
 * checks the filesystem, or grants an action capability.
 */
object AttachmentPresentationPolicy {
    fun templateFor(
        item: AttachmentPresentationItem,
        context: AttachmentPresentationContext,
    ): AttachmentPresentationTemplate {
        if (item.processingState in setOf(
                AttachmentProcessingState.PREPARING,
                AttachmentProcessingState.UPLOADING,
                AttachmentProcessingState.PROCESSING,
            ) && (item.sizeBytes ?: 0L) >= LARGE_FILE_BYTES
        ) {
            return AttachmentPresentationTemplate.LARGE_FILE_PROGRESS
        }
        if (item.kind == AttachmentPresentationKind.AUDIO) return AttachmentPresentationTemplate.AUDIO
        if (item.kind == AttachmentPresentationKind.IMAGE || item.kind == AttachmentPresentationKind.VIDEO) {
            return AttachmentPresentationTemplate.MEDIA
        }
        if (item.kind == AttachmentPresentationKind.TEXT) {
            return if (item.codeLanguage != null || item.previewPolicy == AttachmentPreviewPolicy.CODE_SNIPPET) {
                AttachmentPresentationTemplate.CODE_PREVIEW
            } else AttachmentPresentationTemplate.TEXT_CODE
        }
        if (item.kind == AttachmentPresentationKind.DOCUMENT) return AttachmentPresentationTemplate.DOCUMENT
        return when (context) {
            AttachmentPresentationContext.COMPOSER,
            AttachmentPresentationContext.MESSAGE,
            AttachmentPresentationContext.TOOL_OUTPUT,
            AttachmentPresentationContext.ARTIFACT,
            AttachmentPresentationContext.TRACE,
            AttachmentPresentationContext.WORKSPACE,
            AttachmentPresentationContext.GENUI -> AttachmentPresentationTemplate.GENERIC
        }
    }

    fun templateFor(item: AttachmentPresentationItem): AttachmentPresentationTemplate =
        templateFor(item, item.context)

    fun effectiveState(item: AttachmentPresentationItem): AttachmentProcessingState = item.processingState

    private const val LARGE_FILE_BYTES = 10L * 1024L * 1024L
}
