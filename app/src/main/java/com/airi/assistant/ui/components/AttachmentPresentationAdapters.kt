package com.airi.assistant.ui.components

import com.airi.assistant.agent.loop.tool.AgentFileCard
import com.airi.assistant.execution.AttachmentDeliveryEvidence
import com.airi.assistant.execution.AttachmentDeliveryStatus
import com.airi.assistant.workspace.ArtifactManager

/** Projection for a write_file result; keeps exporter actions outside ChatAttachment. */
fun AgentFileCard.toAttachmentPresentationItem(): AttachmentPresentationItem =
    AttachmentPresentationItem(
        id = "agent-file:$fileName",
        displayName = fileName,
        mimeType = shareMimeType,
        sizeBytes = sizeBytes,
        kind = if (kind == AgentFileCard.Kind.DATA) AttachmentPresentationKind.FILE else AttachmentPresentationKind.TEXT,
        capabilities = AttachmentPresentationCapabilities(open = true, download = true, share = true),
        subtitle = displaySize,
    )

/** Projection for an artifact; file ownership remains with ArtifactManager. */
fun ArtifactManager.Artifact.toAttachmentPresentationItem(): AttachmentPresentationItem {
    val effectiveMime = mimeType.ifBlank { mimeForExtension(physicalExtension.ifBlank { type.ext }) }
    val effectiveKind = when {
        effectiveMime.startsWith("image/") || type == ArtifactManager.ArtifactType.IMAGE -> AttachmentPresentationKind.IMAGE
        effectiveMime.startsWith("video/") || type == ArtifactManager.ArtifactType.VIDEO -> AttachmentPresentationKind.VIDEO
        effectiveMime.startsWith("audio/") || type == ArtifactManager.ArtifactType.AUDIO -> AttachmentPresentationKind.AUDIO
        effectiveMime.startsWith("text/") || effectiveMime in setOf("application/json", "application/xml") -> AttachmentPresentationKind.TEXT
        else -> AttachmentPresentationKind.DOCUMENT
    }
    return AttachmentPresentationItem(
        id = "artifact:$id",
        displayName = name,
        mimeType = effectiveMime,
        sizeBytes = sizeBytes,
        kind = effectiveKind,
        previewData = when {
            effectiveKind == AttachmentPresentationKind.TEXT -> previewSnippet
            effectiveKind == AttachmentPresentationKind.AUDIO && filePath.isNotBlank() -> filePath
            else -> null
        },
        status = if (filePath.isBlank()) AttachmentPresentationStatus.MISSING else AttachmentPresentationStatus.READY,
        statusMessage = provenanceSummary.takeIf { it.isNotBlank() },
        capabilities = AttachmentPresentationCapabilities(
            open = true,
            play = effectiveKind == AttachmentPresentationKind.AUDIO && filePath.isNotBlank(),
            download = true,
            share = true,
        ),
        subtitle = "v$version",
    )

/** Tool/connector output projection with explicit capabilities; no fake Android URI is created. */
fun toolOutputAttachmentPresentation(
    id: String,
    displayName: String,
    mimeType: String,
    sizeBytes: Long? = null,
    status: AttachmentPresentationStatus = AttachmentPresentationStatus.READY,
    statusMessage: String? = null,
    canOpen: Boolean = false,
    canDownload: Boolean = false,
    canShare: Boolean = false,
): AttachmentPresentationItem = AttachmentPresentationItem(
    id = "tool:$id",
    displayName = displayName,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    kind = presentationKindForMime(mimeType),
    status = status,
    statusMessage = statusMessage,
    capabilities = AttachmentPresentationCapabilities(canOpen, false, canDownload, canShare),
)

/** Compact evidence projection. It contains metadata only and never reads or renders payload bytes. */
fun AttachmentDeliveryEvidence.toAttachmentPresentationItem(): AttachmentPresentationItem =
    AttachmentPresentationItem(
        id = "evidence:$attachmentId",
        displayName = attachmentId,
        mimeType = "",
        sizeBytes = bytesIncluded.takeIf { it > 0L },
        kind = AttachmentPresentationKind.FILE,
        status = when (status) {
            AttachmentDeliveryStatus.REJECTED_WITH_REASON -> AttachmentPresentationStatus.ERROR
            else -> AttachmentPresentationStatus.READY
        },
        statusMessage = failureReason.takeIf { it.isNotBlank() }
            ?: "${transport.name.lowercase()}${provider?.let { " · $it" }.orEmpty()}",
        subtitle = buildList {
            if (payloadIncluded) add("payload")
            if (extractedChars > 0) add("$extractedChars chars")
            remoteFileId?.let { add("remote $it") }
        }.joinToString(" · ").ifBlank { null },
    )

/** GenUI can use the same projection for file/media result cards. */
fun genUiMediaAttachmentPresentation(
    id: String,
    displayName: String,
    mimeType: String,
    sizeBytes: Long? = null,
    previewData: Any? = null,
    canOpen: Boolean = false,
    canPlay: Boolean = false,
): AttachmentPresentationItem = AttachmentPresentationItem(
    id = "genui:$id",
    displayName = displayName,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    kind = presentationKindForMime(mimeType),
    previewData = previewData,
    capabilities = AttachmentPresentationCapabilities(open = canOpen, play = canPlay),
)

private fun presentationKindForMime(mimeType: String): AttachmentPresentationKind = when {
    mimeType.startsWith("image/") -> AttachmentPresentationKind.IMAGE
    mimeType.startsWith("video/") -> AttachmentPresentationKind.VIDEO
    mimeType.startsWith("audio/") -> AttachmentPresentationKind.AUDIO
    mimeType.startsWith("text/") || mimeType in setOf("application/json", "application/xml", "text/markdown") -> AttachmentPresentationKind.TEXT
    mimeType.isBlank() -> AttachmentPresentationKind.FILE
    else -> AttachmentPresentationKind.DOCUMENT
}

private fun mimeForExtension(extension: String): String = when (extension.lowercase()) {
    "txt", "md", "log", "kt", "py", "js", "ts", "html", "css", "sql" -> "text/plain"
    "json" -> "application/json"
    "xml" -> "application/xml"
    "pdf" -> "application/pdf"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    "zip" -> "application/zip"
    else -> "application/octet-stream"
}
