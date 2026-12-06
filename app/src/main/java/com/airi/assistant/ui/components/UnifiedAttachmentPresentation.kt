package com.airi.assistant.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.airi.assistant.R
import com.airi.assistant.domain.ChatAttachment
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.core.attachments.AttachmentPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shared geometry. Context-specific layouts must use these tokens. */
object AttachmentPresentationTokens {
    val minTouchTarget = 48.dp
    val collectionSpacing = 8.dp
    val cardRadius = 12.dp
    val thumbnailRadius = 9.dp
    val composerCardWidth = 112.dp
    val composerCardHeight = 92.dp
    val messageMediaMaxWidth = 320.dp
    val messageMediaMinHeight = 96.dp
    val messageMediaMaxHeight = 280.dp
    val messageImagePreviewSize = 120.dp
}

enum class AttachmentPresentationStatus { READY, LOADING, ERROR, UNSUPPORTED, MISSING }

enum class AttachmentPresentationKind { IMAGE, VIDEO, AUDIO, TEXT, DOCUMENT, FILE }

/** Lifecycle state shared by composer, dispatch, delivery evidence and rendered cards. */
enum class AttachmentProcessingState {
    SELECTED,
    PREPARING,
    UPLOADING,
    PROCESSING,
    READY,
    FAILED,
    CANCELLED,
    MISSING,
    UNSUPPORTED,
}

/** Single source of truth for the lifecycle rendered by an attachment item. */
enum class AttachmentPresentationState(
    val status: AttachmentPresentationStatus,
    val processingState: AttachmentProcessingState,
) {
    SELECTED(AttachmentPresentationStatus.READY, AttachmentProcessingState.SELECTED),
    PREPARING(AttachmentPresentationStatus.LOADING, AttachmentProcessingState.PREPARING),
    UPLOADING(AttachmentPresentationStatus.LOADING, AttachmentProcessingState.UPLOADING),
    PROCESSING(AttachmentPresentationStatus.LOADING, AttachmentProcessingState.PROCESSING),
    READY(AttachmentPresentationStatus.READY, AttachmentProcessingState.READY),
    FAILED(AttachmentPresentationStatus.ERROR, AttachmentProcessingState.FAILED),
    CANCELLED(AttachmentPresentationStatus.ERROR, AttachmentProcessingState.CANCELLED),
    MISSING(AttachmentPresentationStatus.MISSING, AttachmentProcessingState.MISSING),
    UNSUPPORTED(AttachmentPresentationStatus.UNSUPPORTED, AttachmentProcessingState.UNSUPPORTED),
}

enum class AttachmentPresentationContext { COMPOSER, MESSAGE, TOOL_OUTPUT, TRACE, ARTIFACT, WORKSPACE, GENUI }

enum class AttachmentPresentationTemplate {
    MEDIA,
    DOCUMENT,
    TEXT_CODE,
    AUDIO,
    GENERIC,
    LARGE_FILE_PROGRESS,
    CODE_PREVIEW,
}

enum class AttachmentPreviewPolicy {
    NONE,
    THUMBNAIL,
    POSTER_FRAME,
    FIRST_PAGE,
    TEXT_SNIPPET,
    CODE_SNIPPET,
    METADATA_ONLY,
}

/** Stable reference to the owner of bytes; it is not an Android URI and grants no action. */
data class AttachmentSourceReference(
    val owner: String,
    val referenceId: String,
    val verified: Boolean = false,
)

/** Typed preview sources; presentation code must not accept arbitrary Any values. */
sealed interface AttachmentPreviewData {
    data class UriSource(val uri: Uri) : AttachmentPreviewData
    data class FilePath(val path: String) : AttachmentPreviewData
    data class BitmapSource(val bitmap: Bitmap) : AttachmentPreviewData
    data class TextSnippet(val value: String) : AttachmentPreviewData
    data class RemoteUrl(val url: String) : AttachmentPreviewData
}

private fun AttachmentPreviewData.toImageModel(): Any = when (this) {
    is AttachmentPreviewData.UriSource -> uri
    is AttachmentPreviewData.FilePath -> path
    is AttachmentPreviewData.BitmapSource -> bitmap
    is AttachmentPreviewData.RemoteUrl -> url
    is AttachmentPreviewData.TextSnippet -> value
}

/** Decorative images may crop; screenshots, scans and documents remain fully visible. */
enum class AttachmentImagePresentation { CONTAIN, CROP }

data class AttachmentPresentationCapabilities(
    val open: Boolean = false,
    val play: Boolean = false,
    val download: Boolean = false,
    val share: Boolean = false,
    val copy: Boolean = false,
)

/**
 * Context-neutral projection shared by chat attachments, generated files, artifacts,
 * tool results and trace evidence. It deliberately does not require a ChatAttachment
 * or invent an Android URI when the source is an app-private file/artifact.
 */
data class AttachmentPresentationItem(
    val id: String,
    val displayName: String,
    val mimeType: String = "",
    val sizeBytes: Long? = null,
    val kind: AttachmentPresentationKind = AttachmentPresentationKind.FILE,
    val extension: String = "",
    val imagePresentation: AttachmentImagePresentation = AttachmentImagePresentation.CONTAIN,
    val previewData: AttachmentPreviewData? = null,
    val previewPolicy: AttachmentPreviewPolicy = AttachmentPreviewPolicy.NONE,
    val state: AttachmentPresentationState = AttachmentPresentationState.READY,
    val statusMessage: String? = null,
    val lineCount: Int? = null,
    val codeLanguage: String? = null,
    val capabilities: AttachmentPresentationCapabilities = AttachmentPresentationCapabilities(),
    val sourceReference: AttachmentSourceReference? = null,
    val subtitle: String? = null,
    val context: AttachmentPresentationContext = AttachmentPresentationContext.MESSAGE,
) {
    val status: AttachmentPresentationStatus get() = state.status
    val processingState: AttachmentProcessingState get() = state.processingState
}

fun ChatAttachment.toAttachmentPresentationItem(
    status: AttachmentPresentationStatus = AttachmentPresentationStatus.READY,
    capabilities: AttachmentPresentationCapabilities? = null,
    context: AttachmentPresentationContext = AttachmentPresentationContext.MESSAGE,
): AttachmentPresentationItem {
    val kind = when {
        normalizedMimeType.startsWith("audio/") -> AttachmentPresentationKind.AUDIO
        contentType == AttachmentPolicy.ContentType.IMAGE -> AttachmentPresentationKind.IMAGE
        contentType == AttachmentPolicy.ContentType.VIDEO -> AttachmentPresentationKind.VIDEO
        contentType == AttachmentPolicy.ContentType.TEXT -> AttachmentPresentationKind.TEXT
        contentType == AttachmentPolicy.ContentType.DOCUMENT -> AttachmentPresentationKind.DOCUMENT
        else -> AttachmentPresentationKind.FILE
    }
    return AttachmentPresentationItem(
        id = uid,
        displayName = safeDisplayName,
        mimeType = normalizedMimeType,
        sizeBytes = sizeBytes,
        kind = kind,
        extension = safeDisplayName.substringAfterLast('.', "").lowercase(),
        codeLanguage = safeDisplayName.presentationCodeLanguage(),
        previewData = when {
            uri != null -> AttachmentPreviewData.UriSource(uri)
            !persistedPath.isNullOrBlank() -> AttachmentPreviewData.FilePath(persistedPath)
            bitmap != null -> AttachmentPreviewData.BitmapSource(bitmap)
            else -> null
        },
        previewPolicy = when (kind) {
            AttachmentPresentationKind.IMAGE -> AttachmentPreviewPolicy.THUMBNAIL
            AttachmentPresentationKind.VIDEO -> AttachmentPreviewPolicy.POSTER_FRAME
            AttachmentPresentationKind.AUDIO -> AttachmentPreviewPolicy.METADATA_ONLY
            AttachmentPresentationKind.TEXT -> AttachmentPreviewPolicy.TEXT_SNIPPET
            AttachmentPresentationKind.DOCUMENT -> if (normalizedMimeType.equals("application/pdf", true)) {
                AttachmentPreviewPolicy.FIRST_PAGE
            } else AttachmentPreviewPolicy.METADATA_ONLY
            AttachmentPresentationKind.FILE -> AttachmentPreviewPolicy.METADATA_ONLY
        },
        state = status.toPresentationState(),
        capabilities = capabilities ?: AttachmentPresentationCapabilities(
            open = true,
            play = kind in setOf(AttachmentPresentationKind.AUDIO, AttachmentPresentationKind.VIDEO) &&
                (uri != null || !persistedPath.isNullOrBlank()),
        ),
        context = context,
        sourceReference = if (uri != null || !persistedPath.isNullOrBlank() || bitmap != null) {
            AttachmentSourceReference("chat", uid, verified = true)
        } else null,
    )
}

private fun String.presentationCodeLanguage(): String? = when (substringAfterLast('.', "").lowercase()) {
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

internal fun AttachmentPresentationStatus.toPresentationState(): AttachmentPresentationState = when (this) {
    AttachmentPresentationStatus.READY -> AttachmentPresentationState.READY
    AttachmentPresentationStatus.LOADING -> AttachmentPresentationState.PROCESSING
    AttachmentPresentationStatus.ERROR -> AttachmentPresentationState.FAILED
    AttachmentPresentationStatus.UNSUPPORTED -> AttachmentPresentationState.UNSUPPORTED
    AttachmentPresentationStatus.MISSING -> AttachmentPresentationState.MISSING
}

internal fun AttachmentProcessingState.toPresentationState(): AttachmentPresentationState = when (this) {
    AttachmentProcessingState.SELECTED -> AttachmentPresentationState.SELECTED
    AttachmentProcessingState.PREPARING -> AttachmentPresentationState.PREPARING
    AttachmentProcessingState.UPLOADING -> AttachmentPresentationState.UPLOADING
    AttachmentProcessingState.PROCESSING -> AttachmentPresentationState.PROCESSING
    AttachmentProcessingState.READY -> AttachmentPresentationState.READY
    AttachmentProcessingState.FAILED -> AttachmentPresentationState.FAILED
    AttachmentProcessingState.CANCELLED -> AttachmentPresentationState.CANCELLED
    AttachmentProcessingState.MISSING -> AttachmentPresentationState.MISSING
    AttachmentProcessingState.UNSUPPORTED -> AttachmentPresentationState.UNSUPPORTED
}

@Composable
fun UnifiedAttachmentCollection(
    attachments: List<ChatAttachment>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    context: AttachmentPresentationContext = AttachmentPresentationContext.COMPOSER,
    processingState: AttachmentProcessingState = AttachmentProcessingState.SELECTED,
    removable: Boolean = false,
    onRemove: (ChatAttachment) -> Unit = {},
    onOpen: (ChatAttachment) -> Unit = {},
) {
    UnifiedAttachmentItemCollection(
        items = attachments.map {
            it.toAttachmentPresentationItem(status = processingState.toPresentationState().status)
                .copy(state = processingState.toPresentationState(), context = context)
        },
        modifier = modifier,
        compact = compact,
        context = context,
        removable = removable,
        onRemove = { item -> attachments.firstOrNull { it.uid == item.id }?.let(onRemove) },
        onOpen = { item -> attachments.firstOrNull { it.uid == item.id }?.let(onOpen) },
    )
}

private fun AttachmentProcessingState.toPresentationStatus(): AttachmentPresentationStatus = when (this) {
    AttachmentProcessingState.SELECTED -> AttachmentPresentationStatus.READY
    AttachmentProcessingState.PREPARING,
    AttachmentProcessingState.UPLOADING,
    AttachmentProcessingState.PROCESSING -> AttachmentPresentationStatus.LOADING
    AttachmentProcessingState.READY -> AttachmentPresentationStatus.READY
    AttachmentProcessingState.FAILED,
    AttachmentProcessingState.CANCELLED -> AttachmentPresentationStatus.ERROR
    AttachmentProcessingState.MISSING -> AttachmentPresentationStatus.MISSING
    AttachmentProcessingState.UNSUPPORTED -> AttachmentPresentationStatus.UNSUPPORTED
}

@Composable
fun UnifiedAttachmentItemCollection(
    items: List<AttachmentPresentationItem>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    plainImage: Boolean = false,
    context: AttachmentPresentationContext = AttachmentPresentationContext.MESSAGE,
    removable: Boolean = false,
    onRemove: (AttachmentPresentationItem) -> Unit = {},
    onOpen: (AttachmentPresentationItem) -> Unit = {},
    onPlay: (AttachmentPresentationItem) -> Unit = {},
) {
    if (items.isEmpty()) return
    if (items.size == 1 || compact || plainImage) {
        LazyRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AttachmentPresentationTokens.collectionSpacing),
        ) {
            items(items, key = { it.id }) { item ->
                    UnifiedAttachmentItemCard(
                        item = item,
                        compact = compact,
                        plainImage = plainImage,
                        context = context,
                    removable = removable,
                    onRemove = { onRemove(item) },
                    onOpen = { onOpen(item) },
                    onPlay = { onPlay(item) },
                )
            }
        }
    } else {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(AttachmentPresentationTokens.collectionSpacing),
        ) {
            items.forEach { item ->
                UnifiedAttachmentItemCard(
                    item = item,
                    plainImage = plainImage,
                    context = context,
                    removable = removable,
                    onRemove = { onRemove(item) },
                    onOpen = { onOpen(item) },
                    onPlay = { onPlay(item) },
                )
            }
        }
    }
}

@Composable
fun UnifiedAttachmentCard(
    attachment: ChatAttachment,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    context: AttachmentPresentationContext = AttachmentPresentationContext.MESSAGE,
    removable: Boolean = false,
    status: AttachmentPresentationStatus = AttachmentPresentationStatus.READY,
    onRemove: () -> Unit = {},
    onOpen: () -> Unit = {},
) {
    UnifiedAttachmentItemCard(
        item = attachment.toAttachmentPresentationItem(status = status),
        modifier = modifier,
        compact = compact,
        context = context,
        removable = removable,
        onRemove = onRemove,
        onOpen = onOpen,
    )
}

@Composable
fun UnifiedAttachmentItemCard(
    item: AttachmentPresentationItem,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    plainImage: Boolean = false,
    context: AttachmentPresentationContext = AttachmentPresentationContext.MESSAGE,
    removable: Boolean = false,
    onRemove: () -> Unit = {},
    onOpen: () -> Unit = {},
    onPlay: () -> Unit = {},
    onDownload: () -> Unit = {},
    onShare: () -> Unit = {},
    onCopy: () -> Unit = {},
    imageLoader: ImageLoader? = null,
) {
    val template = AttachmentPresentationPolicy.templateFor(item, context)
    val typeLabel = item.kind.label()
    val isVisual = template == AttachmentPresentationTemplate.MEDIA && item.kind == AttachmentPresentationKind.IMAGE
    val isVideo = item.kind == AttachmentPresentationKind.VIDEO
    val isAudio = item.kind == AttachmentPresentationKind.AUDIO
    val hasVideoSource = item.previewData != null
    val androidContext = LocalContext.current
    var videoPoster by remember(item.id, item.previewData) { mutableStateOf<Bitmap?>(null) }
    var showVideoPlayer by remember(item.id, item.previewData) { mutableStateOf(false) }
    var activeVideoView by remember(item.id, item.previewData) { mutableStateOf<VideoView?>(null) }
    var videoPlaybackError by remember(item.id, item.previewData) { mutableStateOf(false) }
    LaunchedEffect(item.id, item.previewData, isVideo) {
        videoPoster = if (isVideo && item.previewData != null) {
            extractVideoPoster(androidContext, item.previewData)
        } else null
    }
    DisposableEffect(item.id, item.previewData, showVideoPlayer) {
        onDispose {
            activeVideoView?.runCatching { stopPlayback() }
            activeVideoView = null
        }
    }
    val audioPlayer = remember(item.id, item.previewData) { mutableStateOf<MediaPlayer?>(null) }
    var audioPlaying by remember(item.id, item.previewData) { mutableStateOf(false) }
    var audioLoading by remember(item.id, item.previewData) { mutableStateOf(false) }
    var audioError by remember(item.id, item.previewData) { mutableStateOf(false) }
    DisposableEffect(item.id, item.previewData) {
        onDispose {
            audioPlayer.value?.runCatching { reset() }
            audioPlayer.value?.runCatching { release() }
            audioPlayer.value = null
            audioPlaying = false
            audioLoading = false
        }
    }
    fun toggleAudio() {
        if (!isAudio || item.previewData == null || audioLoading) return
        val current = audioPlayer.value
        if (current?.isPlaying == true) {
            current.pause()
            audioPlaying = false
            return
        }
        if (current != null) {
            runCatching { current.start() }
                .onSuccess { audioPlaying = true }
                .onFailure { audioError = true }
            return
        }
        val player = MediaPlayer()
        audioPlayer.value = player
        audioLoading = true
        audioError = false
        runCatching {
            when (val source = item.previewData) {
                is AttachmentPreviewData.UriSource -> player.setDataSource(androidContext, source.uri)
                is AttachmentPreviewData.FilePath -> player.setDataSource(source.path)
                is AttachmentPreviewData.RemoteUrl -> player.setDataSource(source.url)
                else -> error("Audio source is not a URI, file path, or remote URL")
            }
            player.setOnPreparedListener {
                audioLoading = false
                audioPlaying = true
                it.start()
            }
            player.setOnCompletionListener {
                audioPlaying = false
                audioPlayer.value?.runCatching { release() }
                audioPlayer.value = null
            }
            player.setOnErrorListener { failed, _, _ ->
                audioLoading = false
                audioPlaying = false
                audioError = true
                failed.runCatching { release() }
                audioPlayer.value = null
                true
            }
            player.prepareAsync()
        }.onFailure {
            audioLoading = false
            audioPlaying = false
            audioError = true
            player.runCatching { release() }
            audioPlayer.value = null
        }
    }
    val cardModifier = if (compact) {
        modifier.size(AttachmentPresentationTokens.composerCardWidth, AttachmentPresentationTokens.composerCardHeight)
    } else {
        val maxWidth = when (template) {
            AttachmentPresentationTemplate.AUDIO,
            AttachmentPresentationTemplate.DOCUMENT,
            AttachmentPresentationTemplate.TEXT_CODE,
            AttachmentPresentationTemplate.CODE_PREVIEW,
            AttachmentPresentationTemplate.GENERIC,
            AttachmentPresentationTemplate.LARGE_FILE_PROGRESS -> 360.dp
            AttachmentPresentationTemplate.MEDIA -> AttachmentPresentationTokens.messageMediaMaxWidth
        }
        modifier.sizeIn(minWidth = 112.dp, maxWidth = maxWidth)
            .heightIn(
                min = if (template == AttachmentPresentationTemplate.AUDIO) 72.dp else AttachmentPresentationTokens.messageMediaMinHeight,
                max = if (template == AttachmentPresentationTemplate.AUDIO) 112.dp else AttachmentPresentationTokens.messageMediaMaxHeight,
            )
    }
    val semanticsDescription = stringResource(
        R.string.attachment_content_description,
        item.displayName,
        typeLabel,
        item.statusMessage?.let { ", $it" }.orEmpty(),
    )
    if (plainImage && isVisual && item.previewData != null) {
        Box(
            modifier = modifier
                .size(AttachmentPresentationTokens.messageImagePreviewSize)
                .clip(RoundedCornerShape(16.dp))
                .clickable(enabled = item.capabilities.open, onClick = onOpen)
                .semantics {
                    contentDescription = semanticsDescription
                    role = if (item.capabilities.open) Role.Button else Role.Image
                },
            contentAlignment = Alignment.Center,
        ) {
            val imageRequest = ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                .data(item.previewData.toImageModel())
                .crossfade(true)
                .build()
            if (imageLoader != null) {
                AsyncImage(
                    model = imageRequest,
                    imageLoader = imageLoader,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = item.imagePresentation.toContentScale(),
                )
            } else {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = item.imagePresentation.toContentScale(),
                )
            }
        }
        return
    }
    if (plainImage && isVisual && item.previewData == null) {
        val missingMetadata = listOfNotNull(
            item.extension.takeIf { it.isNotBlank() },
            item.sizeBytes?.let(::formatSize),
            stringResource(R.string.attachment_state_missing).takeIf { item.status == AttachmentPresentationStatus.MISSING },
        ).joinToString(" · ").ifBlank { stringResource(R.string.attachment_state_missing) }
        Surface(
            modifier = modifier
                .sizeIn(minWidth = 160.dp, maxWidth = 320.dp, minHeight = 64.dp, maxHeight = 72.dp)
                .clickable(enabled = item.capabilities.open, onClick = onOpen)
                .semantics {
                    contentDescription = semanticsDescription
                    role = if (item.capabilities.open) Role.Button else Role.Image
                },
            shape = RoundedCornerShape(16.dp),
            color = AiriTheme.surfaceVariant,
            border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.45f)),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(item.icon(), contentDescription = null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.displayName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = AiriTheme.onSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(textDirection = if (item.extension.isNotBlank() || '.' in item.displayName) TextDirection.Ltr else TextDirection.Content),
                    )
                    Text(
                        if (item.status == AttachmentPresentationStatus.MISSING) missingMetadata else metadataLine(item),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        style = TextStyle(textDirection = TextDirection.Ltr),
                    )
                }
                if (item.status.isFailure) Text("!", color = AiriTheme.error, fontWeight = FontWeight.Bold)
            }
        }
        return
    }
    Surface(
        modifier = cardModifier
            .clip(RoundedCornerShape(AttachmentPresentationTokens.cardRadius))
            .clickable(enabled = item.capabilities.open, onClick = onOpen)
            .semantics {
                contentDescription = semanticsDescription
                role = if (item.capabilities.open) Role.Button else Role.Image
                if (item.processingState != AttachmentProcessingState.READY) {
                    liveRegion = LiveRegionMode.Polite
                }
            },
        shape = RoundedCornerShape(AttachmentPresentationTokens.cardRadius),
        color = AiriTheme.surfaceVariant,
        border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.62f)),
        tonalElevation = 1.dp,
    ) {
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isVisual || isVideo) Modifier.aspectRatio(
                                if (compact) 1.16f else videoPoster?.let { it.width.toFloat() / it.height.coerceAtLeast(1) }?.coerceIn(0.8f, 2.4f) ?: (16f / 9f),
                            ) else Modifier.height(if (compact) 54.dp else 76.dp),
                        )
                        .padding(4.dp)
                        .clip(RoundedCornerShape(AttachmentPresentationTokens.thumbnailRadius))
                        .background(AiriTheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    val textPreview = item.previewData as? AttachmentPreviewData.TextSnippet
                    if ((template == AttachmentPresentationTemplate.CODE_PREVIEW || template == AttachmentPresentationTemplate.TEXT_CODE) && textPreview != null) {
                        Text(
                            text = textPreview.value,
                            modifier = Modifier.fillMaxWidth().padding(6.dp),
                            color = AiriTheme.onSurface,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            maxLines = 8,
                            overflow = TextOverflow.Clip,
                        )
                    } else if (isVisual && item.previewData != null) {
                        val imageRequest = ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
                            .data(item.previewData?.toImageModel())
                            .crossfade(true)
                            .build()
                        if (imageLoader != null) {
                            AsyncImage(
                                model = imageRequest,
                                imageLoader = imageLoader,
                                contentDescription = item.displayName,
                                modifier = Modifier.fillMaxWidth(),
                                contentScale = item.imagePresentation.toContentScale(),
                            )
                        } else {
                            AsyncImage(
                                model = imageRequest,
                                contentDescription = item.displayName,
                                modifier = Modifier.fillMaxWidth(),
                                contentScale = item.imagePresentation.toContentScale(),
                            )
                        }
                    } else if (isVideo && videoPoster != null) {
                        Image(
                            bitmap = videoPoster!!.asImageBitmap(),
                            contentDescription = stringResource(R.string.attachment_video_preview, item.displayName),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                    } else {
                        Icon(item.icon(), typeLabel, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(if (compact) 28.dp else 34.dp))
                    }
                    if (isVideo && item.capabilities.play && hasVideoSource) {
                        MediaActionButton(
                            icon = Icons.Outlined.PlayArrow,
                            label = stringResource(R.string.attachment_play_video),
                            onClick = { showVideoPlayer = true; onPlay() },
                        )
                    } else if (isAudio && item.capabilities.play) {
                        MediaActionButton(
                            icon = if (audioPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            label = when {
                                audioLoading -> stringResource(R.string.attachment_loading_audio)
                                audioPlaying -> stringResource(R.string.attachment_pause_audio)
                                else -> stringResource(R.string.attachment_play_audio)
                            },
                            onClick = {
                                toggleAudio()
                                onPlay()
                            },
                        )
                    }
                    if (item.status == AttachmentPresentationStatus.LOADING || audioLoading) Text("…", color = AiriTheme.onSurface, fontWeight = FontWeight.Bold)
                    if (audioError) Text(stringResource(R.string.attachment_audio_unavailable), color = AiriTheme.error, fontSize = 10.sp, modifier = Modifier.padding(top = 42.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.displayName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = AiriTheme.onSurface,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(textDirection = if (item.extension.isNotBlank() || '.' in item.displayName) TextDirection.Ltr else TextDirection.Content),
                        )
                        Text(
                            metadataLine(item),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = AiriTheme.onSurfaceVariant,
                            fontSize = 10.sp,
                            style = TextStyle(textDirection = TextDirection.Ltr),
                        )
                    }
                    if (item.status.isFailure) Text("!", color = AiriTheme.error, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
                }
                if (item.capabilities.open || item.capabilities.download || item.capabilities.share || item.capabilities.copy) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (item.capabilities.open) AttachmentAction(Icons.Outlined.FolderOpen, stringResource(R.string.attachment_open), onOpen)
                        if (item.capabilities.download) AttachmentAction(Icons.Outlined.FileDownload, stringResource(R.string.attachment_save), onDownload)
                        if (item.capabilities.share) AttachmentAction(Icons.Outlined.Share, stringResource(R.string.attachment_share), onShare)
                        if (item.capabilities.copy) AttachmentAction(Icons.Outlined.ContentCopy, stringResource(R.string.attachment_copy), onCopy)
                    }
                }
            }
            if (removable) {
                IconButton(onClick = onRemove, modifier = Modifier.size(AttachmentPresentationTokens.minTouchTarget).align(Alignment.TopStart)) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.attachment_remove, item.displayName), tint = AiriTheme.onSurfaceVariant)
                }
            }
        }
    }
    if (showVideoPlayer && isVideo && item.capabilities.play && hasVideoSource) {
        Dialog(onDismissRequest = {
            activeVideoView?.runCatching { stopPlayback() }
            activeVideoView = null
            showVideoPlayer = false
        }) {
            Surface(
                shape = RoundedCornerShape(AttachmentPresentationTokens.cardRadius),
                color = AiriTheme.surface,
                border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.7f)),
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(item.displayName, color = AiriTheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    AndroidView(
                        factory = { playerContext ->
                            VideoView(playerContext).apply {
                                activeVideoView = this
                                val controller = MediaController(playerContext)
                                controller.setAnchorView(this)
                                setMediaController(controller)
                                when (val source = item.previewData) {
                                    is AttachmentPreviewData.UriSource -> setVideoURI(source.uri)
                                    is AttachmentPreviewData.FilePath -> setVideoPath(source.path)
                                    is AttachmentPreviewData.RemoteUrl -> setVideoURI(Uri.parse(source.url))
                                    else -> videoPlaybackError = true
                                }
                                setOnPreparedListener { controller.show(0) }
                                setOnErrorListener { _, _, _ -> videoPlaybackError = true; true }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().aspectRatio(
                            videoPoster?.let { it.width.toFloat() / it.height.coerceAtLeast(1) }?.coerceIn(0.8f, 2.4f) ?: (16f / 9f),
                        ),
                    )
                    if (videoPlaybackError) {
                        Text(stringResource(R.string.attachment_video_unavailable), color = AiriTheme.error, modifier = Modifier.padding(top = 6.dp))
                    }
                    TextButton(onClick = {
                        activeVideoView?.runCatching { stopPlayback() }
                        activeVideoView = null
                        showVideoPlayer = false
                    }, modifier = Modifier.align(Alignment.End)) {
                        Text(stringResource(R.string.attachment_close), color = AiriTheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Extract one downscaled sync frame away from the UI thread; unsupported or expired URIs fall back silently. */
internal suspend fun extractVideoPoster(context: Context, source: AttachmentPreviewData?): Bitmap? = withContext(Dispatchers.IO) {
    val retriever = MediaMetadataRetriever()
    try {
        when (source) {
            is AttachmentPreviewData.UriSource -> retriever.setDataSource(context.applicationContext, source.uri)
            is AttachmentPreviewData.FilePath -> retriever.setDataSource(source.path)
            is AttachmentPreviewData.RemoteUrl -> retriever.setDataSource(source.url, emptyMap())
            else -> return@withContext null
        }
        var width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 640
        var height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 360
        val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
        if (rotation == 90 || rotation == 270) width = height.also { height = width }
        width = width.coerceAtLeast(1)
        height = height.coerceAtLeast(1)
        val scale = minOf(1f, 640f / width, 480f / height)
        val targetWidth = (width * scale).toInt().coerceAtLeast(1)
        val targetHeight = (height * scale).toInt().coerceAtLeast(1)
        val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, targetWidth, targetHeight)
        } else {
            retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { original ->
                if (original.width <= 640 && original.height <= 480) original
                else Bitmap.createScaledBitmap(original, targetWidth, targetHeight, true).also { scaled ->
                    if (scaled !== original) original.recycle()
                }
            }
        }
        frame
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

@Composable
private fun MediaActionButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.62f), modifier = Modifier.size(AttachmentPresentationTokens.minTouchTarget).clickable(onClick = onClick)) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun AttachmentAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = AttachmentPresentationTokens.minTouchTarget)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = AiriTheme.onSurfaceVariant)
        Spacer(Modifier.width(3.dp))
        Text(label, color = AiriTheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
    }
}

private val AttachmentPresentationStatus.isFailure: Boolean
    get() = this == AttachmentPresentationStatus.ERROR || this == AttachmentPresentationStatus.UNSUPPORTED || this == AttachmentPresentationStatus.MISSING

@Composable
private fun metadataLine(item: AttachmentPresentationItem): String {
    val ext = item.displayName.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.uppercase()
    val size = item.sizeBytes?.takeIf { it >= 0L }?.let(::formatSize)
    val state = when (item.status) {
        AttachmentPresentationStatus.READY -> item.statusMessage
        AttachmentPresentationStatus.LOADING -> stringResource(R.string.attachment_state_loading)
        AttachmentPresentationStatus.ERROR -> item.statusMessage ?: stringResource(R.string.attachment_state_preview_failed)
        AttachmentPresentationStatus.UNSUPPORTED -> item.statusMessage ?: stringResource(R.string.attachment_state_unsupported)
        AttachmentPresentationStatus.MISSING -> item.statusMessage ?: stringResource(R.string.attachment_state_missing)
    }
    return listOfNotNull(ext, size, item.subtitle, state).joinToString(" · ").ifBlank { stringResource(R.string.attachment_state_generic) }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

@Composable
private fun AttachmentPresentationKind.label(): String = when (this) {
    AttachmentPresentationKind.IMAGE -> stringResource(R.string.attachment_type_image)
    AttachmentPresentationKind.VIDEO -> stringResource(R.string.attachment_type_video)
    AttachmentPresentationKind.AUDIO -> stringResource(R.string.attachment_type_audio)
    AttachmentPresentationKind.TEXT -> stringResource(R.string.attachment_type_text)
    AttachmentPresentationKind.DOCUMENT -> stringResource(R.string.attachment_type_document)
    AttachmentPresentationKind.FILE -> stringResource(R.string.attachment_type_file)
}

private fun AttachmentImagePresentation.toContentScale(): ContentScale = when (this) {
    AttachmentImagePresentation.CONTAIN -> ContentScale.Fit
    AttachmentImagePresentation.CROP -> ContentScale.Crop
}

private fun AttachmentPresentationItem.icon() = when (kind) {
    AttachmentPresentationKind.IMAGE -> Icons.Default.Image
    AttachmentPresentationKind.VIDEO -> Icons.Outlined.Videocam
    AttachmentPresentationKind.AUDIO -> Icons.Outlined.GraphicEq
    AttachmentPresentationKind.TEXT -> Icons.Outlined.Description
    AttachmentPresentationKind.DOCUMENT -> Icons.Outlined.Article
    AttachmentPresentationKind.FILE -> Icons.Default.AttachFile
}

/** Collapses only projections that carry the same stable source identity. */
fun deduplicateAttachmentPresentationItems(items: List<AttachmentPresentationItem>): List<AttachmentPresentationItem> = buildList {
    val seen = linkedSetOf<String>()
    items.forEach { item ->
        val source = item.sourceReference?.let { "${it.owner}\u0000${it.referenceId}" }
        val identity = source ?: item.id.takeIf { it.isNotBlank() } ?: return@forEach
        if (seen.add(identity)) add(item)
    }
}

fun AttachmentPresentationItem.template(): AttachmentPresentationTemplate =
    AttachmentPresentationPolicy.templateFor(this)
