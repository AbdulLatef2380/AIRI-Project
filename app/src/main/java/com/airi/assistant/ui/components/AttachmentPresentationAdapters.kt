package com.airi.assistant.ui.components

import com.airi.assistant.agent.loop.tool.AgentFileCard
import com.airi.assistant.execution.AttachmentDeliveryEvidence
import com.airi.assistant.execution.AttachmentDeliveryStage
import com.airi.assistant.execution.AttachmentDeliveryStatus
import com.airi.assistant.ui.text.AssistantToolOutput
import com.airi.assistant.workspace.ArtifactManager
import com.google.gson.JsonParser

/** Projection for a write_file result; keeps exporter actions outside ChatAttachment. */
fun AgentFileCard.toAttachmentPresentationItem(): AttachmentPresentationItem =
    AttachmentPresentationItem(
        id = "agent-file:$fileName",
        displayName = fileName,
        mimeType = shareMimeType,
        sizeBytes = sizeBytes,
        kind = if (kind == AgentFileCard.Kind.DATA) AttachmentPresentationKind.FILE else AttachmentPresentationKind.TEXT,
        extension = fileName.substringAfterLast('.', "").lowercase(),
        previewPolicy = if (kind == AgentFileCard.Kind.DATA) AttachmentPreviewPolicy.METADATA_ONLY else AttachmentPreviewPolicy.CODE_SNIPPET,
        codeLanguage = codeLanguageFor(fileName),
        state = AttachmentPresentationState.READY,
        capabilities = AttachmentPresentationCapabilities(open = true, download = true, share = true),
        sourceReference = AttachmentSourceReference("agent-file", fileName, verified = true),
        subtitle = displaySize,
        context = AttachmentPresentationContext.ARTIFACT,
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
    // This projection is synchronous and is also used directly from Compose. The actual
    // filesystem/hash verification is suspend and remains enforced by ArtifactPreviewScreen
    // before opening bytes; here we only expose the recorded integrity evidence.
    val verifiedOnDisk = filePath.isNotBlank() && contentHash.isNotBlank() &&
        sizeBytes in 0L..ArtifactManager.MAX_BINARY_ARTIFACT_BYTES
    return AttachmentPresentationItem(
        id = "artifact:$id",
        displayName = name,
        mimeType = effectiveMime,
        sizeBytes = sizeBytes,
        kind = effectiveKind,
        extension = physicalExtension.ifBlank { name.substringAfterLast('.', "") }.lowercase(),
        previewData = when {
            effectiveKind == AttachmentPresentationKind.TEXT -> previewSnippet?.let(AttachmentPreviewData::TextSnippet)
            effectiveKind in setOf(AttachmentPresentationKind.AUDIO, AttachmentPresentationKind.VIDEO) && filePath.isNotBlank() -> AttachmentPreviewData.FilePath(filePath)
            else -> null
        },
        previewPolicy = when (effectiveKind) {
            AttachmentPresentationKind.IMAGE -> AttachmentPreviewPolicy.THUMBNAIL
            AttachmentPresentationKind.VIDEO -> AttachmentPreviewPolicy.POSTER_FRAME
            AttachmentPresentationKind.AUDIO -> AttachmentPreviewPolicy.METADATA_ONLY
            AttachmentPresentationKind.TEXT -> if (codeLanguageFor(name) != null) AttachmentPreviewPolicy.CODE_SNIPPET else AttachmentPreviewPolicy.TEXT_SNIPPET
            AttachmentPresentationKind.DOCUMENT -> if (effectiveMime.equals("application/pdf", true)) AttachmentPreviewPolicy.FIRST_PAGE else AttachmentPreviewPolicy.METADATA_ONLY
            AttachmentPresentationKind.FILE -> AttachmentPreviewPolicy.METADATA_ONLY
        },
        state = when {
            filePath.isBlank() -> AttachmentPresentationStatus.MISSING
            verifiedOnDisk -> AttachmentPresentationStatus.READY
            else -> AttachmentPresentationStatus.ERROR
        }.toPresentationState(),
        statusMessage = when {
            verifiedOnDisk -> provenanceSummary.takeIf { it.isNotBlank() }
            else -> null
        },
        capabilities = AttachmentPresentationCapabilities(
            open = verifiedOnDisk,
            play = effectiveKind in setOf(AttachmentPresentationKind.AUDIO, AttachmentPresentationKind.VIDEO) && verifiedOnDisk,
            download = verifiedOnDisk,
            share = verifiedOnDisk,
        ),
        sourceReference = AttachmentSourceReference("artifact", id, verified = verifiedOnDisk),
        codeLanguage = codeLanguageFor(name),
        lineCount = previewSnippet?.lineSequence()?.count(),
        subtitle = "v$version",
        context = AttachmentPresentationContext.ARTIFACT,
    )
}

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
    extension = displayName.substringAfterLast('.', "").lowercase(),
    previewPolicy = AttachmentPreviewPolicy.METADATA_ONLY,
        state = status.toPresentationState(),
    statusMessage = statusMessage,
    capabilities = AttachmentPresentationCapabilities(canOpen, false, canDownload, canShare),
    context = AttachmentPresentationContext.TOOL_OUTPUT,
)

/** Actual tool results are visible metadata; their body stays in the existing expandable output card. */
fun AssistantToolOutput.toAttachmentPresentationItem(): AttachmentPresentationItem =
    toolOutputAttachmentPresentation(
        id = id,
        displayName = toolName,
        mimeType = "text/plain",
        sizeBytes = text.toByteArray(Charsets.UTF_8).size.toLong(),
        status = AttachmentPresentationStatus.READY,
        statusMessage = "Tool output",
        canOpen = false,
        canDownload = false,
        canShare = false,
    ).copy(subtitle = "Step $step")

/** Restores visible descriptors from an imported JSON manifest without claiming local file access. */
fun attachmentManifestPresentationItems(json: String?): List<AttachmentPresentationItem> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        JsonParser.parseString(json).asJsonArray.mapIndexedNotNull { index, element ->
            val entry = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapIndexedNotNull null
            val fileName = entry.get("file_name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            if (fileName.isBlank() || fileName == "." || fileName == ".." || '/' in fileName || '\\' in fileName) {
                return@mapIndexedNotNull null
            }
            val mime = entry.get("mime_type")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val kindName = entry.get("kind")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val kind = presentationKindForMime(mime).takeUnless { it == AttachmentPresentationKind.FILE }
                ?: runCatching { AttachmentPresentationKind.valueOf(kindName) }.getOrDefault(AttachmentPresentationKind.FILE)
            val displayName = entry.get("display_name")?.takeIf { it.isJsonPrimitive }?.asString
                ?.takeIf { it.isNotBlank() } ?: fileName
            val id = entry.get("uid")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
                ?: entry.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
                ?: fileName
            AttachmentPresentationItem(
                id = "manifest:$id:$index",
                displayName = displayName,
                mimeType = mime,
                sizeBytes = entry.get("size_bytes")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.asLong?.takeIf { it >= 0L },
                kind = kind,
                extension = fileName.substringAfterLast('.', "").lowercase(),
                previewPolicy = AttachmentPreviewPolicy.METADATA_ONLY,
                state = AttachmentPresentationState.MISSING,
                statusMessage = "File bytes are not included in JSON export",
        capabilities = AttachmentPresentationCapabilities(),
        subtitle = "Metadata only",
                context = AttachmentPresentationContext.MESSAGE,
            )
        }
    }.getOrDefault(emptyList())
}

internal data class ManifestImagePreviewMerge(
    val items: List<AttachmentPresentationItem>,
    val legacyPreviewConsumed: Boolean,
)

/** Reattaches an available legacy image source to its richer manifest row instead of rendering it twice. */
internal fun mergeLegacyImagePreviewIntoManifest(
    manifestItems: List<AttachmentPresentationItem>,
    legacyImage: AttachmentPresentationItem?,
): ManifestImagePreviewMerge {
    if (legacyImage?.kind != AttachmentPresentationKind.IMAGE) {
        return ManifestImagePreviewMerge(manifestItems, legacyPreviewConsumed = false)
    }
    val imageIndex = manifestItems.indexOfFirst { it.kind == AttachmentPresentationKind.IMAGE }
    if (imageIndex < 0) return ManifestImagePreviewMerge(manifestItems, legacyPreviewConsumed = false)

    val manifestImage = manifestItems[imageIndex]
    val mergedImage = if (manifestImage.previewData == null && legacyImage.previewData != null) {
        manifestImage.copy(
            previewData = legacyImage.previewData,
            previewPolicy = AttachmentPreviewPolicy.THUMBNAIL,
            state = AttachmentPresentationState.READY,
            statusMessage = null,
            subtitle = null,
            capabilities = legacyImage.capabilities,
            sourceReference = legacyImage.sourceReference,
            imagePresentation = legacyImage.imagePresentation,
        )
    } else {
        manifestImage
    }
    val mergedItems = manifestItems.toMutableList().apply { this[imageIndex] = mergedImage }
    return ManifestImagePreviewMerge(mergedItems, legacyPreviewConsumed = true)
}

/** Compact evidence projection. It contains metadata only and never reads or renders payload bytes. */
fun AttachmentDeliveryEvidence.toAttachmentPresentationItem(): AttachmentPresentationItem =
    AttachmentPresentationItem(
        id = "evidence:$attachmentId",
        displayName = attachmentId,
        mimeType = "",
        sizeBytes = bytesIncluded.takeIf { it > 0L },
        kind = AttachmentPresentationKind.FILE,
        state = when {
            isProvenDelivery() -> AttachmentProcessingState.READY
            status == AttachmentDeliveryStatus.REJECTED_WITH_REASON -> AttachmentProcessingState.FAILED
            status.name.startsWith("PREPARED") -> AttachmentProcessingState.FAILED
            else -> AttachmentProcessingState.FAILED
        }.toPresentationState(),
        statusMessage = failureReason.takeIf { it.isNotBlank() }
            ?: "${transport.name.lowercase()}${provider?.let { " · $it" }.orEmpty()}",
        subtitle = buildList {
            if (payloadIncluded) add("payload")
            if (extractedChars > 0) add("$extractedChars chars")
            remoteFileId?.let { add("remote $it") }
        }.joinToString(" · ").ifBlank { null },
        sourceReference = remoteFileId?.let { AttachmentSourceReference("remote", it, verified = isProvenDelivery()) },
        context = AttachmentPresentationContext.TRACE,
    )

private fun AttachmentDeliveryEvidence.isProvenDelivery(): Boolean = when (status) {
    AttachmentDeliveryStatus.SENT_NATIVE -> payloadIncluded &&
        AttachmentDeliveryStage.HTTP_REQUEST_DISPATCHED in stages &&
        AttachmentDeliveryStage.PROVIDER_RESPONSE_RECEIVED in stages
    AttachmentDeliveryStatus.SENT_EXTRACTED_TEXT,
    AttachmentDeliveryStatus.SENT_LOCAL_VISION,
    AttachmentDeliveryStatus.SENT_SAMPLED_MEDIA -> payloadIncluded &&
        AttachmentDeliveryStage.EXECUTION_REQUEST_BUILT in stages &&
        AttachmentDeliveryStage.MODEL_RESPONSE_COMPLETED in stages
    AttachmentDeliveryStatus.SENT_LOCAL_REFERENCE ->
        AttachmentDeliveryStage.MODEL_RESPONSE_COMPLETED in stages
    AttachmentDeliveryStatus.PREPARED_EXTRACTED_TEXT,
    AttachmentDeliveryStatus.PREPARED_LOCAL_VISION,
    AttachmentDeliveryStatus.REJECTED_WITH_REASON -> false
}

/** GenUI can use the same projection for file/media result cards. */
fun genUiMediaAttachmentPresentation(
    id: String,
    displayName: String,
    mimeType: String,
    sizeBytes: Long? = null,
    previewData: AttachmentPreviewData? = null,
    canOpen: Boolean = false,
    canPlay: Boolean = false,
): AttachmentPresentationItem = AttachmentPresentationItem(
    id = "genui:$id",
    displayName = displayName,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    kind = presentationKindForMime(mimeType),
    previewData = previewData,
    extension = displayName.substringAfterLast('.', "").lowercase(),
    previewPolicy = when (presentationKindForMime(mimeType)) {
        AttachmentPresentationKind.IMAGE -> AttachmentPreviewPolicy.THUMBNAIL
        AttachmentPresentationKind.VIDEO -> AttachmentPreviewPolicy.POSTER_FRAME
        AttachmentPresentationKind.AUDIO -> AttachmentPreviewPolicy.METADATA_ONLY
        AttachmentPresentationKind.TEXT -> AttachmentPreviewPolicy.TEXT_SNIPPET
        else -> AttachmentPreviewPolicy.METADATA_ONLY
    },
    state = AttachmentPresentationState.READY,
    capabilities = AttachmentPresentationCapabilities(open = canOpen, play = canPlay),
    context = AttachmentPresentationContext.GENUI,
)

private fun codeLanguageFor(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
    "kt", "kts" -> "kotlin"
    "java" -> "java"
    "py" -> "python"
    "js", "jsx" -> "javascript"
    "ts", "tsx" -> "typescript"
    "json" -> "json"
    "xml" -> "xml"
    "html", "htm" -> "html"
    "css" -> "css"
    "sql" -> "sql"
    "md" -> "markdown"
    "sh", "bash" -> "shell"
    else -> null
}

private fun AttachmentPresentationStatus.toProcessingState(): AttachmentProcessingState = when (this) {
    AttachmentPresentationStatus.READY -> AttachmentProcessingState.READY
    AttachmentPresentationStatus.LOADING -> AttachmentProcessingState.PROCESSING
    AttachmentPresentationStatus.ERROR -> AttachmentProcessingState.FAILED
    AttachmentPresentationStatus.UNSUPPORTED -> AttachmentProcessingState.UNSUPPORTED
    AttachmentPresentationStatus.MISSING -> AttachmentProcessingState.MISSING
}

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
