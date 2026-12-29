@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.airi.assistant.ui.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.airi.assistant.R
import com.airi.assistant.domain.ChatAttachment
import com.airi.assistant.ui.text.BidiAwareMarkdownRenderer
import com.airi.assistant.ui.theme.AiriTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PREVIEW_CHARS = 60_000
private val TEXT_EXTENSIONS = setOf(
    "txt", "md", "markdown", "json", "csv", "xml", "yaml", "yml", "log", "py", "kt", "java",
    "js", "ts", "html", "css", "sh", "c", "cpp", "h", "swift", "dart", "sql", "gradle", "kts",
)

/** Reads the start of a text attachment; null when it cannot be read. */
private fun readPreview(context: Context, attachment: ChatAttachment): Pair<String, Boolean>? = runCatching {
    val file = attachment.persistedPath?.let { java.io.File(it) }?.takeIf { it.isFile }
    val stream = file?.inputStream() ?: attachment.uri?.let { context.contentResolver.openInputStream(it) }
    stream?.bufferedReader()?.use { reader ->
        val buffer = CharArray(PREVIEW_CHARS + 1)
        var size = 0
        while (size < buffer.size) {
            val read = reader.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
        String(buffer, 0, minOf(size, PREVIEW_CHARS)) to (size > PREVIEW_CHARS)
    }
}.getOrNull()

/** Full-screen viewer: the content itself, with pill actions on top. */
@Composable
internal fun AiriAttachmentViewer(
    attachment: ChatAttachment,
    onDismiss: () -> Unit,
    siblings: List<ChatAttachment> = emptyList(),
) {
    val context = LocalContext.current
    // Swipe between the files of the same message.
    val items = remember(attachment, siblings) {
        if (siblings.any { it.uid == attachment.uid }) siblings.map { if (it.uid == attachment.uid) attachment else it }
        else listOf(attachment)
    }
    val pager = rememberPagerState(initialPage = items.indexOfFirst { it.uid == attachment.uid }.coerceAtLeast(0)) { items.size }
    val current = items[pager.currentPage.coerceIn(items.indices)]
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf<ChatAttachment?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { target ->
        val source = saving ?: return@rememberLauncherForActivityResult
        saving = null
        if (target == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) { copyTo(context, source, target) }
            android.widget.Toast.makeText(
                context, if (saved) R.string.viewer_saved else R.string.viewer_save_failed, android.widget.Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val name = current.safeDisplayName
    val extension = name.substringAfterLast('.', "").lowercase()
    var info by remember { mutableStateOf(false) }

    fun send(action: String) {
        val uri = current.uri ?: return
        val mime = current.normalizedMimeType.ifBlank { "*/*" }
        val intent = Intent(action).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (action == Intent.ACTION_SEND) intent.setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
        else intent.setDataAndType(uri, mime)
        runCatching { context.startActivity(Intent.createChooser(intent, name)) }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = AiriTheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill(Icons.Outlined.Close, R.string.close, onDismiss)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground)
                        Text(extension.uppercase(), fontSize = 12.sp, color = AiriTheme.onSurfaceVariant)
                    }
                    if (current.uri != null || current.persistedPath != null) {
                        Pill(Icons.Outlined.Download, R.string.attachment_save) { saving = current; saver.launch(name) }
                        Spacer(Modifier.width(6.dp))
                    }
                    if (current.uri != null) {
                        Pill(Icons.Outlined.Share, R.string.attachment_share) { send(Intent.ACTION_SEND) }
                        Spacer(Modifier.width(6.dp))
                    }
                    Box {
                        Pill(Icons.Outlined.MoreVert, R.string.more_options) { menu = true }
                        DropdownMenu(menu, { menu = false }, Modifier.background(AiriTheme.surfaceVariant)) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.attachment_preview_title)) },
                                leadingIcon = { Icon(Icons.Outlined.Info, null) },
                                onClick = { menu = false; info = !info },
                            )
                            if (current.uri != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.open_attachment)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) },
                                    onClick = { menu = false; send(Intent.ACTION_VIEW) },
                                )
                            }
                        }
                    }
                }
                if (info) {
                    val size = current.sizeBytes?.let { android.text.format.Formatter.formatShortFileSize(context, it) }
                    Text(
                        listOfNotNull(name, current.normalizedMimeType.ifBlank { null }, size).joinToString("\n"),
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                        fontSize = 13.sp, color = AiriTheme.onSurfaceVariant,
                    )
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    HorizontalPager(pager, Modifier.fillMaxSize(), key = { items[it].uid }) { page ->
                        AttachmentPage(items[page]) { send(Intent.ACTION_VIEW) }
                    }
                    if (items.size > 1) {
                        Text(
                            "${pager.currentPage + 1} / ${items.size}",
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)
                                .background(AiriTheme.surfaceVariant, RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            fontSize = 13.sp, color = AiriTheme.onBackground,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentPage(attachment: ChatAttachment, onOpen: () -> Unit) {
    val name = attachment.safeDisplayName
    val extension = name.substringAfterLast('.', "").lowercase()
    val isText = !attachment.isVisualImage &&
        (extension in TEXT_EXTENSIONS || attachment.normalizedMimeType.startsWith("text/"))
    Surface(
        Modifier.fillMaxSize(),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = AiriTheme.surface,
    ) {
        val model: Any? = attachment.uri ?: attachment.bitmap ?: attachment.persistedPath?.let { java.io.File(it) }
        when {
            attachment.isVisualImage && model != null -> ZoomableImage(model, name)
            isText -> TextContent(attachment, markdown = extension == "md" || extension == "markdown")
            else -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.InsertDriveFile, null, Modifier.size(64.dp), tint = AiriTheme.onSurfaceVariant)
                if (attachment.uri != null) {
                    TextButton(onClick = onOpen) { Text(stringResource(R.string.open_attachment)) }
                }
            }
        }
    }
}

private fun copyTo(context: Context, source: ChatAttachment, target: android.net.Uri): Boolean = runCatching {
    val file = source.persistedPath?.let { java.io.File(it) }?.takeIf { it.isFile }
    val input = file?.inputStream() ?: source.uri?.let { context.contentResolver.openInputStream(it) }
    input?.use { from ->
        context.contentResolver.openOutputStream(target)?.use { from.copyTo(it); true }
    } ?: false
}.getOrDefault(false)

@Composable
private fun Pill(icon: ImageVector, label: Int, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(44.dp).background(AiriTheme.surfaceVariant, CircleShape)) {
        Icon(icon, stringResource(label), Modifier.size(20.dp), tint = AiriTheme.onBackground)
    }
}

@Composable
private fun ZoomableImage(model: Any, name: String) {
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    AsyncImage(
        model = model,
        contentDescription = name,
        modifier = Modifier.fillMaxSize().clipToBounds()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1 || scale > 1f) {
                            scale = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                            offset = if (scale == 1f) Offset.Zero else offset + event.calculatePan()
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
    )
}

@Composable
private fun TextContent(attachment: ChatAttachment, markdown: Boolean) {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var content by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    LaunchedEffect(attachment.uid) {
        content = withContext(Dispatchers.IO) { readPreview(context, attachment) }
        loading = false
    }
    val loaded = content
    when {
        loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        loaded == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
            Icon(Icons.Outlined.ErrorOutline, stringResource(R.string.attachment_preview_title), tint = AiriTheme.error)
        }
        else -> SelectionContainer {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                if (markdown) {
                    BidiAwareMarkdownRenderer(text = loaded.first, textColor = AiriTheme.onSurface)
                } else {
                    Text(loaded.first, fontSize = 13.sp, lineHeight = 20.sp, fontFamily = FontFamily.Monospace,
                        color = AiriTheme.onSurface)
                }
                if (loaded.second) Text("…", color = AiriTheme.onSurfaceVariant)
            }
        }
    }
}
