package com.airi.assistant.ui.components

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.airi.assistant.domain.ChatAttachment
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.core.attachments.AttachmentPolicy

/** Shared attachment geometry. Context-specific layouts must use these tokens. */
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
}

enum class AttachmentPresentationStatus { READY, LOADING, ERROR, UNSUPPORTED, MISSING }

@Composable
fun UnifiedAttachmentCollection(
    attachments: List<ChatAttachment>,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    removable: Boolean = false,
    onRemove: (ChatAttachment) -> Unit = {},
    onOpen: (ChatAttachment) -> Unit = {},
) {
    if (attachments.isEmpty()) return
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AttachmentPresentationTokens.collectionSpacing),
    ) {
        items(attachments, key = { it.uid }) { attachment ->
            UnifiedAttachmentCard(
                attachment = attachment,
                compact = compact,
                removable = removable,
                onRemove = { onRemove(attachment) },
                onOpen = { onOpen(attachment) },
            )
        }
    }
}

@Composable
fun UnifiedAttachmentCard(
    attachment: ChatAttachment,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    removable: Boolean = false,
    status: AttachmentPresentationStatus = AttachmentPresentationStatus.READY,
    onRemove: () -> Unit = {},
    onOpen: () -> Unit = {},
) {
    val typeLabel = attachmentTypeLabel(attachment)
    val media = attachment.uri ?: attachment.bitmap
    val visual = attachment.contentType == AttachmentPolicy.ContentType.IMAGE
    val video = attachment.contentType == AttachmentPolicy.ContentType.VIDEO
    val cardModifier = if (compact) {
        modifier.size(AttachmentPresentationTokens.composerCardWidth, AttachmentPresentationTokens.composerCardHeight)
    } else {
        modifier.sizeIn(minWidth = 112.dp, maxWidth = AttachmentPresentationTokens.messageMediaMaxWidth)
            .heightIn(min = AttachmentPresentationTokens.messageMediaMinHeight, max = AttachmentPresentationTokens.messageMediaMaxHeight)
    }
    Surface(
        modifier = cardModifier
            .clip(RoundedCornerShape(AttachmentPresentationTokens.cardRadius))
            .clickable(onClick = onOpen)
            .semantics {
                contentDescription = "${attachment.safeDisplayName}, $typeLabel"
                role = Role.Button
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
                        .then(if (visual || video) Modifier.aspectRatio(if (compact) 1.16f else 1.55f) else Modifier.height(if (compact) 54.dp else 76.dp))
                        .padding(4.dp)
                        .clip(RoundedCornerShape(AttachmentPresentationTokens.thumbnailRadius))
                        .background(AiriTheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    if (visual && media != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current).data(media).crossfade(true).build(),
                            contentDescription = typeLabel,
                            modifier = Modifier.fillMaxWidth(),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Icon(attachmentIcon(attachment), typeLabel, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(if (compact) 28.dp else 34.dp))
                    }
                    if (video) {
                        Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.62f), modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Outlined.PlayArrow, "Play", tint = Color.White, modifier = Modifier.padding(9.dp))
                        }
                    }
                    if (status == AttachmentPresentationStatus.LOADING) {
                        Text("…", color = AiriTheme.onSurface, fontWeight = FontWeight.Bold)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(attachment.safeDisplayName, maxLines = 1, overflow = TextOverflow.Ellipsis, color = AiriTheme.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        Text(metadataLine(attachment, status), maxLines = 1, overflow = TextOverflow.Ellipsis, color = AiriTheme.onSurfaceVariant, fontSize = 10.sp)
                    }
                    if (status == AttachmentPresentationStatus.ERROR || status == AttachmentPresentationStatus.UNSUPPORTED || status == AttachmentPresentationStatus.MISSING) {
                        Text("!", color = AiriTheme.error, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
            if (removable) {
                IconButton(onClick = onRemove, modifier = Modifier.size(AttachmentPresentationTokens.minTouchTarget).align(Alignment.TopStart)) {
                    Icon(Icons.Outlined.Close, "Remove ${attachment.safeDisplayName}", tint = AiriTheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun metadataLine(attachment: ChatAttachment, status: AttachmentPresentationStatus): String {
    val ext = attachment.safeDisplayName.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.uppercase()
    val size = attachment.displaySize
    val state = when (status) {
        AttachmentPresentationStatus.READY -> null
        AttachmentPresentationStatus.LOADING -> "Loading"
        AttachmentPresentationStatus.ERROR -> "Preview failed"
        AttachmentPresentationStatus.UNSUPPORTED -> "Unsupported"
        AttachmentPresentationStatus.MISSING -> "Missing"
    }
    return listOfNotNull(ext, size, state).joinToString(" · ").ifBlank { "Attachment" }
}

private fun attachmentTypeLabel(attachment: ChatAttachment): String = when (attachment.contentType) {
    AttachmentPolicy.ContentType.IMAGE -> "Image"
    AttachmentPolicy.ContentType.VIDEO -> "Video"
    AttachmentPolicy.ContentType.TEXT -> "Text"
    AttachmentPolicy.ContentType.DOCUMENT -> "Document"
    AttachmentPolicy.ContentType.FILE -> "File"
}

private fun attachmentIcon(attachment: ChatAttachment) = when (attachment.contentType) {
    AttachmentPolicy.ContentType.IMAGE -> Icons.Default.Image
    AttachmentPolicy.ContentType.VIDEO -> Icons.Outlined.Videocam
    AttachmentPolicy.ContentType.TEXT -> Icons.Outlined.Description
    AttachmentPolicy.ContentType.DOCUMENT -> Icons.Outlined.Article
    AttachmentPolicy.ContentType.FILE -> Icons.Default.AttachFile
}
