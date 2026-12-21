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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.isSpecified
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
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
    /** Room reserved around a composer preview so its 48dp remove target sits on the corner. */
    val badgeGutter = 8.dp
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
    /** Legacy flag: the layout is now derived from [context] by [AttachmentLayoutPolicy]. */
    compact: Boolean = false,
    plainImage: Boolean = false,
    context: AttachmentPresentationContext = AttachmentPresentationContext.MESSAGE,
    removable: Boolean = false,
    onRemove: (AttachmentPresentationItem) -> Unit = {},
    onOpen: (AttachmentPresentationItem) -> Unit = {},
    onPlay: (AttachmentPresentationItem) -> Unit = {},
) {
    if (items.isEmpty()) return
    val family = AttachmentLayoutPolicy.familyOf(context)
    // The collection measures what its real parent offers; no card may be wider than that.
    BoxWithConstraints(modifier = modifier.testTag(AttachmentTestTags.COLLECTION)) {
        val available = maxWidth.value.takeIf { it.isFinite() } ?: AttachmentLayoutPolicy.FALLBACK_AVAILABLE_DP
        when (family) {
            AttachmentLayoutFamily.COMPOSER -> {
                // One ordered horizontal strip. A single item needs no scrolling container.
                if (items.size == 1) {
                    AttachmentCollectionCard(items[0], context, plainImage, removable, available, null, onRemove, onOpen, onPlay)
                } else {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(AttachmentPresentationTokens.collectionSpacing),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        items(items, key = { it.id }) { item ->
                            AttachmentCollectionCard(item, context, plainImage, removable, available, null, onRemove, onOpen, onPlay)
                        }
                    }
                }
            }
            AttachmentLayoutFamily.TRACE -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items.forEach { item ->
                    AttachmentCollectionCard(item, context, plainImage, removable, available, null, onRemove, onOpen, onPlay)
                }
            }
            AttachmentLayoutFamily.MESSAGE, AttachmentLayoutFamily.OUTPUT -> {
                val media = items.filter { it.hasDrawableVisual() }
                val others = items.filterNot { it.hasDrawableVisual() }
                val spec = AttachmentLayoutPolicy.resolveCollection(context, media.size, others.size, available)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.Start) {
                    when (spec.mediaLayout) {
                        AttachmentMediaCollectionLayout.NONE -> Unit
                        AttachmentMediaCollectionLayout.SINGLE ->
                            AttachmentCollectionCard(media[0], context, plainImage, removable, spec.mediaGroupWidthDp, null, onRemove, onOpen, onPlay)
                        AttachmentMediaCollectionLayout.GRID ->
                            Column(verticalArrangement = Arrangement.spacedBy(AttachmentLayoutPolicy.GRID_GAP_DP.dp)) {
                                media.chunked(spec.gridColumns).forEach { rowItems ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(AttachmentLayoutPolicy.GRID_GAP_DP.dp)) {
                                        rowItems.forEach { item ->
                                            AttachmentCollectionCard(item, context, plainImage, removable, spec.mediaGroupWidthDp, spec.gridCell, onRemove, onOpen, onPlay)
                                        }
                                    }
                                }
                            }
                    }
                    others.forEach { item ->
                        AttachmentCollectionCard(item, context, plainImage, removable, available, null, onRemove, onOpen, onPlay)
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentCollectionCard(
    item: AttachmentPresentationItem,
    context: AttachmentPresentationContext,
    plainImage: Boolean,
    removable: Boolean,
    availableWidthDp: Float,
    layoutOverride: AttachmentLayoutSpec?,
    onRemove: (AttachmentPresentationItem) -> Unit,
    onOpen: (AttachmentPresentationItem) -> Unit,
    onPlay: (AttachmentPresentationItem) -> Unit,
) {
    UnifiedAttachmentItemCard(
        item = item,
        plainImage = plainImage,
        context = context,
        removable = removable,
        onRemove = { onRemove(item) },
        onOpen = { onOpen(item) },
        onPlay = { onPlay(item) },
        availableWidthDp = availableWidthDp,
        layoutOverride = layoutOverride,
    )
}

/** True when an image/video item has a source the card can really draw (not a text snippet). */
internal fun AttachmentPresentationItem.hasDrawableVisual(): Boolean = AttachmentLayoutPolicy.isVisualMedia(
    kind,
    hasDrawableSource = previewData != null && previewData !is AttachmentPreviewData.TextSnippet,
)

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
    /** Legacy flag: the layout is now derived from [context] by [AttachmentLayoutPolicy]. */
    compact: Boolean = false,
    /** True inside a message thread: media carries no caption (the viewer shows the name). */
    plainImage: Boolean = false,
    /** Null means "use the context the projection declared" (artifact, tool output, ...). */
    context: AttachmentPresentationContext? = null,
    removable: Boolean = false,
    onRemove: () -> Unit = {},
    onOpen: () -> Unit = {},
    onPlay: () -> Unit = {},
    /** Secondary actions render only when the item declares the capability AND a handler exists. */
    onDownload: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    imageLoader: ImageLoader? = null,
    /** Width the parent really offers; measured from the parent constraints when null. */
    availableWidthDp: Float? = null,
    layoutOverride: AttachmentLayoutSpec? = null,
) {
    val layoutContext = context ?: item.context
    val typeLabel = item.kind.label()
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
    val semanticsDescription = stringResource(
        R.string.attachment_content_description,
        item.displayName,
        typeLabel,
        item.statusMessage?.let { ", $it" }.orEmpty(),
    )
    val saveLabel = stringResource(R.string.attachment_save)
    val shareLabel = stringResource(R.string.attachment_share)
    val copyLabel = stringResource(R.string.attachment_copy)
    val moreLabel = stringResource(R.string.attachment_more_actions)
    val family = AttachmentLayoutPolicy.familyOf(layoutContext)
    val drawableSource = item.previewData != null && item.previewData !is AttachmentPreviewData.TextSnippet
    var imageRatio by remember(item.id, item.previewData) {
        mutableStateOf((item.previewData as? AttachmentPreviewData.BitmapSource)?.bitmap?.let { it.width.toFloat() / it.height.coerceAtLeast(1) })
    }
    var actionsMenuOpen by remember(item.id) { mutableStateOf(false) }
    val posterRatio = videoPoster?.let { it.width.toFloat() / it.height.coerceAtLeast(1) }
    val mediaRatio = if (isVideo) posterRatio else imageRatio
    val shape = RoundedCornerShape(AttachmentPresentationTokens.cardRadius)
    val outline = AiriTheme.outline.copy(alpha = 0.55f)
    val failed = item.status.isFailure
    val loading = item.status == AttachmentPresentationStatus.LOADING || audioLoading
    val canOpen = item.capabilities.open
    val itemSemantics: androidx.compose.ui.semantics.SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = semanticsDescription
        role = if (canOpen) Role.Button else Role.Image
        if (item.processingState != AttachmentProcessingState.READY) liveRegion = LiveRegionMode.Polite
    }
    val secondaryActions = buildList {
        if (family == AttachmentLayoutFamily.MESSAGE || family == AttachmentLayoutFamily.OUTPUT) {
            if (item.capabilities.download && onDownload != null) add(AttachmentSecondaryAction(Icons.Outlined.FileDownload, saveLabel, onDownload))
            if (item.capabilities.share && onShare != null) add(AttachmentSecondaryAction(Icons.Outlined.Share, shareLabel, onShare))
            if (item.capabilities.copy && onCopy != null) add(AttachmentSecondaryAction(Icons.Outlined.ContentCopy, copyLabel, onCopy))
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val measured = maxWidth.value.takeIf { it.isFinite() }
        val available = availableWidthDp ?: measured ?: AttachmentLayoutPolicy.FALLBACK_AVAILABLE_DP
        val spec = layoutOverride ?: AttachmentLayoutPolicy.resolve(layoutContext, item.kind, drawableSource, available, mediaRatio)
        when (spec.variant) {
            AttachmentLayoutVariant.MEDIA_THUMB -> {
                val gutter = if (removable) AttachmentPresentationTokens.badgeGutter else 0.dp
                val side = spec.widthDp.dp
                Box(Modifier.size(side + gutter)) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .size(side)
                            .testTag(AttachmentTestTags.item(item.id))
                            .clip(shape)
                            .background(AiriTheme.surface)
                            .border(1.dp, outline, shape)
                            .clickable(enabled = canOpen, onClick = onOpen)
                            .semantics(properties = itemSemantics),
                        contentAlignment = Alignment.Center,
                    ) {
                        AttachmentMediaVisual(
                            item = item, isVideo = isVideo, videoPoster = videoPoster, imageLoader = imageLoader,
                            contentScale = item.contentScaleFor(spec.variant),
                            iconSize = 24.dp, typeLabel = typeLabel,
                            modifier = Modifier.fillMaxSize(),
                            onImageRatio = { imageRatio = it },
                        )
                        if (loading) AttachmentProgressOverlay()
                        if (isVideo) {
                            Icon(
                                Icons.Outlined.Videocam, null, tint = Color.White,
                                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(16.dp)
                                    .background(Color.Black.copy(alpha = 0.5f), CircleShape).padding(2.dp),
                            )
                        }
                        if (failed) AttachmentFailureMark(Modifier.align(Alignment.TopStart))
                    }
                    if (removable) AttachmentRemoveBadge(item.displayName, onRemove, Modifier.align(Alignment.TopEnd).testTag(AttachmentTestTags.remove(item.id)))
                }
            }

            AttachmentLayoutVariant.MEDIA_BOUNDED -> {
                val showCaption = !plainImage && layoutOverride == null && AttachmentLayoutPolicy.showsMediaCaption(layoutContext)
                Column(Modifier.width(spec.widthDp.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = Modifier
                            .size(spec.widthDp.dp, spec.heightDp.dp)
                            .testTag(AttachmentTestTags.item(item.id))
                            .clip(shape)
                            .background(AiriTheme.surface)
                            .border(1.dp, outline, shape)
                            .clickable(enabled = canOpen, onClick = onOpen)
                            .semantics(properties = itemSemantics),
                        contentAlignment = Alignment.Center,
                    ) {
                        AttachmentMediaVisual(
                            item = item, isVideo = isVideo, videoPoster = videoPoster, imageLoader = imageLoader,
                            contentScale = item.contentScaleFor(spec.variant),
                            iconSize = 34.dp, typeLabel = typeLabel,
                            modifier = Modifier.fillMaxSize(),
                            onImageRatio = { imageRatio = it },
                        )
                        if (isVideo && item.capabilities.play && hasVideoSource) {
                            MediaActionButton(
                                icon = Icons.Outlined.PlayArrow,
                                label = stringResource(R.string.attachment_play_video),
                                onClick = { showVideoPlayer = true; onPlay() },
                            )
                        }
                        if (loading) AttachmentProgressOverlay()
                        if (failed) AttachmentFailureMark(Modifier.align(Alignment.TopStart))
                    }
                    if (showCaption) {
                        AttachmentFileName(item.displayName, fontSize = 12.sp, tagPrefix = AttachmentTestTags.fileName(item.id))
                        AttachmentMetaLine(item, failed, 10.sp)
                    }
                }
            }

            AttachmentLayoutVariant.DOC_TILE, AttachmentLayoutVariant.AUDIO_PLAYER -> {
                val isComposer = family == AttachmentLayoutFamily.COMPOSER
                val gutter = if (isComposer && removable) AttachmentPresentationTokens.badgeGutter else 0.dp
                val tileWidth = spec.widthDp.dp
                val actionMode = AttachmentLayoutPolicy.secondaryActionMode(secondaryActions.size)
                // Tiles use a minimum height so large font scales grow the tile instead of clipping text.
                val outerModifier = if (isComposer) {
                    Modifier.width(tileWidth + gutter).heightIn(min = spec.heightDp.dp + gutter)
                } else Modifier.width(tileWidth)
                Box(outerModifier) {
                    val tileModifier = if (isComposer) {
                        Modifier.align(Alignment.BottomStart).padding(top = gutter).width(tileWidth).heightIn(min = spec.heightDp.dp)
                    } else Modifier.fillMaxWidth().heightIn(min = spec.heightDp.dp)
                    Surface(
                        modifier = tileModifier
                            .testTag(AttachmentTestTags.item(item.id))
                            .clip(shape)
                            .clickable(enabled = canOpen, onClick = onOpen)
                            .semantics(properties = itemSemantics),
                        shape = shape,
                        color = AiriTheme.surfaceVariant,
                        border = BorderStroke(1.dp, outline),
                        tonalElevation = 1.dp,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = spec.heightDp.dp)
                                .padding(
                                    start = 10.dp,
                                    end = if (actionMode != AttachmentSecondaryActionMode.NONE) 2.dp else 10.dp,
                                    top = 8.dp,
                                    bottom = 8.dp,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (spec.variant == AttachmentLayoutVariant.AUDIO_PLAYER && item.capabilities.play) {
                                val audioLabel = when {
                                    audioLoading -> stringResource(R.string.attachment_loading_audio)
                                    audioPlaying -> stringResource(R.string.attachment_pause_audio)
                                    else -> stringResource(R.string.attachment_play_audio)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(AttachmentPresentationTokens.minTouchTarget)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button, onClickLabel = audioLabel) { toggleAudio(); onPlay() }
                                        .semantics { contentDescription = audioLabel },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        Modifier.size(spec.iconBoxDp.dp).clip(CircleShape).background(AiriTheme.primary.copy(alpha = 0.18f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (audioLoading) {
                                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = AiriTheme.primary)
                                        } else {
                                            Icon(
                                                if (audioPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                                null, tint = AiriTheme.primary, modifier = Modifier.size(22.dp),
                                            )
                                        }
                                    }
                                }
                            } else {
                                Box(
                                    Modifier.size(spec.iconBoxDp.dp).clip(RoundedCornerShape(10.dp)).background(AiriTheme.surface),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (loading) {
                                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = AiriTheme.primary)
                                    } else {
                                        Icon(item.icon(), null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                                    }
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                                AttachmentFileName(item.displayName, fontSize = 13.sp, tagPrefix = AttachmentTestTags.fileName(item.id))
                                AttachmentMetaLine(item, failed, 11.sp)
                                val snippet = (item.previewData as? AttachmentPreviewData.TextSnippet)?.value
                                    ?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
                                if (!isComposer && snippet != null) {
                                    Text(
                                        snippet,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = AiriTheme.onSurfaceVariant,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        style = TextStyle(textDirection = TextDirection.Ltr),
                                    )
                                }
                                if (loading && !isComposer) {
                                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp), color = AiriTheme.primary)
                                }
                                if (audioError) {
                                    Text(stringResource(R.string.attachment_audio_unavailable), color = AiriTheme.error, fontSize = 10.sp)
                                }
                            }
                            when (actionMode) {
                                AttachmentSecondaryActionMode.NONE -> Unit
                                AttachmentSecondaryActionMode.INLINE -> {
                                    val action = secondaryActions.first()
                                    IconButton(onClick = action.onClick, modifier = Modifier.size(AttachmentPresentationTokens.minTouchTarget)) {
                                        Icon(action.icon, action.label, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                    }
                                }
                                AttachmentSecondaryActionMode.OVERFLOW -> Box {
                                    IconButton(
                                        onClick = { actionsMenuOpen = true },
                                        modifier = Modifier.size(AttachmentPresentationTokens.minTouchTarget),
                                    ) {
                                        Icon(Icons.Outlined.MoreVert, moreLabel, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                    }
                                    DropdownMenu(expanded = actionsMenuOpen, onDismissRequest = { actionsMenuOpen = false }) {
                                        secondaryActions.forEach { action ->
                                            DropdownMenuItem(
                                                text = { Text(action.label) },
                                                leadingIcon = { Icon(action.icon, null, modifier = Modifier.size(20.dp)) },
                                                onClick = { actionsMenuOpen = false; action.onClick() },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (isComposer && removable) AttachmentRemoveBadge(item.displayName, onRemove, Modifier.align(Alignment.TopEnd).testTag(AttachmentTestTags.remove(item.id)))
                }
            }

            AttachmentLayoutVariant.TRACE_ROW -> {
                // Evidence only: it becomes tappable solely when the projection declares a real open action.
                val rowModifier = Modifier
                    .testTag(AttachmentTestTags.item(item.id))
                    .width(spec.widthDp.dp)
                    .heightIn(min = if (canOpen) AttachmentPresentationTokens.minTouchTarget else spec.heightDp.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(AiriTheme.surfaceVariant.copy(alpha = 0.6f))
                Row(
                    modifier = (if (canOpen) rowModifier.clickable(role = Role.Button, onClick = onOpen) else rowModifier)
                        .semantics { contentDescription = semanticsDescription }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        item.icon(), null,
                        tint = if (failed) AiriTheme.error else AiriTheme.onSurfaceVariant,
                        modifier = Modifier.size(spec.iconBoxDp.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        AttachmentFileName(item.displayName, fontSize = 12.sp, tagPrefix = AttachmentTestTags.fileName(item.id))
                        AttachmentMetaLine(item, failed, 10.sp)
                    }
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
                    }, modifier = Modifier.align(Alignment.End).heightIn(min = AttachmentPresentationTokens.minTouchTarget)) {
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

private class AttachmentSecondaryAction(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val label: String,
    val onClick: () -> Unit,
)

/**
 * Single place that draws a file name, driven by [AttachmentFileNamePolicy].
 *
 * The stem and the extension are separate runs: only the stem is ellipsized, so ".pdf"/".md"
 * stays readable. The row takes the direction of the name itself (first strong character),
 * so an Arabic name is right-aligned with its extension at the far end and an English name is
 * left-aligned, whatever the app locale is. The extension is always an LTR run.
 */
@Composable
private fun AttachmentFileName(name: String, fontSize: TextUnit, modifier: Modifier = Modifier, tagPrefix: String? = null) {
    val display = remember(name) { AttachmentFileNamePolicy.parse(name) }
    val rtl = display.direction == FileNameDirection.RTL
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(
            modifier = modifier.fillMaxWidth().then(if (tagPrefix != null) Modifier.testTag(tagPrefix) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                display.stem,
                modifier = Modifier.weight(1f, fill = false).then(if (tagPrefix != null) Modifier.testTag("$tagPrefix:stem") else Modifier),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = AiriTheme.onSurface,
                fontSize = fontSize,
                fontWeight = FontWeight.Medium,
                style = TextStyle(textDirection = if (rtl) TextDirection.Rtl else TextDirection.Ltr),
            )
            if (display.extension.isNotEmpty()) {
                Text(
                    display.extensionWithDot,
                    modifier = if (tagPrefix != null) Modifier.testTag("$tagPrefix:ext") else Modifier,
                    maxLines = 1,
                    softWrap = false,
                    color = AiriTheme.onSurface,
                    fontSize = fontSize,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(textDirection = TextDirection.Ltr),
                )
            }
        }
    }
}

/** Type/size/status line; aligned with the file name so both read as one block in either script. */
@Composable
private fun AttachmentMetaLine(item: AttachmentPresentationItem, failed: Boolean, fontSize: TextUnit) {
    val rtl = AttachmentFileNamePolicy.direction(AttachmentFileNamePolicy.sanitize(item.displayName)) == FileNameDirection.RTL
    Text(
        metadataLine(item),
        modifier = Modifier.fillMaxWidth(),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        color = if (failed) AiriTheme.error else AiriTheme.onSurfaceVariant,
        fontSize = fontSize,
        style = TextStyle(textDirection = if (rtl) TextDirection.Rtl else TextDirection.Ltr),
    )
}

/** Draws the real preview source (image, video poster) or the kind icon; reports the intrinsic image ratio. */
@Composable
private fun AttachmentMediaVisual(
    item: AttachmentPresentationItem,
    isVideo: Boolean,
    videoPoster: Bitmap?,
    imageLoader: ImageLoader?,
    contentScale: ContentScale,
    iconSize: androidx.compose.ui.unit.Dp,
    typeLabel: String,
    modifier: Modifier = Modifier,
    onImageRatio: (Float) -> Unit,
) {
    val data = item.previewData
    when {
        item.kind == AttachmentPresentationKind.IMAGE && data != null && data !is AttachmentPreviewData.TextSnippet -> {
            val request = ImageRequest.Builder(LocalContext.current)
                .data(data.toImageModel())
                .crossfade(true)
                .build()
            val reportSize: (AsyncImagePainter.State.Success) -> Unit = { state ->
                val size = state.painter.intrinsicSize
                if (size.isSpecified && size.width > 0f && size.height > 0f) onImageRatio(size.width / size.height)
            }
            if (imageLoader != null) {
                AsyncImage(
                    model = request,
                    imageLoader = imageLoader,
                    contentDescription = null,
                    modifier = modifier,
                    contentScale = contentScale,
                    onSuccess = reportSize,
                )
            } else {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    modifier = modifier,
                    contentScale = contentScale,
                    onSuccess = reportSize,
                )
            }
        }
        isVideo && videoPoster != null -> Image(
            bitmap = videoPoster.asImageBitmap(),
            contentDescription = stringResource(R.string.attachment_video_preview, item.displayName),
            modifier = modifier,
            contentScale = ContentScale.Fit,
        )
        else -> Box(modifier, contentAlignment = Alignment.Center) {
            Icon(item.icon(), typeLabel, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(iconSize))
        }
    }
}

@Composable
private fun AttachmentProgressOverlay() {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
    }
}

@Composable
private fun AttachmentFailureMark(modifier: Modifier = Modifier) {
    Text(
        "!",
        color = Color.White,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        modifier = modifier.padding(4.dp).size(16.dp).background(AiriTheme.error, CircleShape),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

/** Small corner badge whose touch target is still 48dp. */
@Composable
private fun AttachmentRemoveBadge(name: String, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.attachment_remove, name)
    Box(
        modifier = modifier
            .size(AttachmentPresentationTokens.minTouchTarget)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onRemove)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.TopEnd,
    ) {
        Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.72f), modifier = Modifier.size(22.dp)) {
            Icon(Icons.Outlined.Close, null, tint = Color.White, modifier = Modifier.padding(4.dp))
        }
    }
}

@Composable
private fun MediaActionButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.62f), modifier = Modifier.size(AttachmentPresentationTokens.minTouchTarget).clickable(onClick = onClick)) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.padding(12.dp))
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

/** Fit by default so nothing meaningful is cropped; Crop only when declared and the variant allows it. */
private fun AttachmentPresentationItem.contentScaleFor(variant: AttachmentLayoutVariant): ContentScale =
    if (imagePresentation == AttachmentImagePresentation.CROP && AttachmentLayoutPolicy.allowsCrop(variant)) ContentScale.Crop
    else ContentScale.Fit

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
