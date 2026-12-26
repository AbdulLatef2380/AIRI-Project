package com.airi.assistant.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.memory.dao.ChatSessionSummary
import com.airi.assistant.ui.theme.*
import com.airi.assistant.ui.viewmodel.ChatViewModel
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HistoryScreen(viewModel: ChatViewModel, onBack: () -> Unit, onSessionSelected: () -> Unit) {
    Scaffold(
        containerColor = AiriTheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.history_title), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Outlined.Close, stringResource(R.string.close), tint = AiriTheme.onBackground) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AiriTheme.background)
            )
        }
    ) { padding ->
        SessionHistoryList(
            viewModel = viewModel,
            onSessionSelected = onSessionSelected,
            onNewChat = { viewModel.clearMessages(); onSessionSelected() },
            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
        )
    }
}

/** Shared by the history screen and the side panel so both offer the same actions. */
@Composable
internal fun SessionHistoryList(
    viewModel: ChatViewModel,
    onSessionSelected: () -> Unit,
    onNewChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val archivedSessions by viewModel.archivedSessions.collectAsStateWithLifecycle()
    val favoriteSessionIds by viewModel.favoriteSessionIds.collectAsStateWithLifecycle()
    val currentSessionId by viewModel.currentSessionId.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var sessionToDelete by remember { mutableStateOf<ChatSessionSummary?>(null) }
    var renameTarget by remember { mutableStateOf<ChatSessionSummary?>(null) }
    var renameDraft by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { viewModel.getAllSessions() }
    val contentMatches by produceState(emptySet<String>(), query, sessions, archivedSessions) {
        delay(250) // wait for a pause in typing before querying the database
        value = viewModel.searchSessionContent(query)
    }
    val source = if (showArchived) archivedSessions else sessions
    val visible = remember(source, query, contentMatches) { HistoryListPolicy.search(source, query, contentMatches) }
    val sections = remember(visible) { HistoryListPolicy.sections(visible, System.currentTimeMillis()) }

    Column(modifier.fillMaxSize().imePadding().padding(horizontal = 14.dp)) {
        if (showArchived || archivedSessions.isNotEmpty()) {
            FilterChip(
                selected = showArchived,
                onClick = { showArchived = !showArchived },
                label = { Text(stringResource(R.string.history_archived, archivedSessions.size)) },
                leadingIcon = { Icon(Icons.Outlined.Archive, null, modifier = Modifier.size(18.dp)) },
            )
        }

        // The list takes the remaining height so the search bar stays at the bottom.
        if (sections.isEmpty()) {
            val message = when {
                query.isNotBlank() -> R.string.history_no_results
                showArchived -> R.string.history_archived_empty
                else -> R.string.history_no_sessions
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(stringResource(message), color = AiriTheme.onSurfaceVariant.copy(.6f), textAlign = TextAlign.Center)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 8.dp),
            ) {
                sections.forEach { (section, entries) ->
                    item(key = "section-${section.name}") {
                        Text(
                            stringResource(sectionTitle(section)),
                            color = AiriTheme.onSurfaceVariant.copy(.7f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 12.dp, bottom = 2.dp).semantics { heading() },
                        )
                    }
                    items(entries, key = { it.id }) { session ->
                        HistorySessionItem(
                            session = session,
                            section = section,
                            icon = historySessionIcon(viewModel.sessionIconKey(session)),
                            isCurrent = session.id == currentSessionId,
                            isArchived = showArchived,
                            isFavorite = session.id in favoriteSessionIds,
                            onSelect = { viewModel.loadSession(session.id); onSessionSelected() },
                            onDelete = { sessionToDelete = session },
                            onRename = { renameDraft = session.title; renameTarget = session },
                            onPin = { viewModel.setSessionPinned(session.id, !session.isPinned) },
                            onFavorite = { viewModel.setSessionFavorite(session.id, session.id !in favoriteSessionIds) },
                            onArchive = {
                                if (showArchived) viewModel.unarchiveSession(session.id) else viewModel.archiveSession(session.id)
                            },
                            onShare = { shareSession(context, session, context.getString(R.string.history_share)) },
                        )
                    }
                }
            }
        }
        HistoryBottomBar(query = query, onQueryChange = { query = it.take(100) }, onNewChat = onNewChat)
    }

    sessionToDelete?.let { session ->
        AlertDialog(
            onDismissRequest = { sessionToDelete = null }, containerColor = AiriTheme.surface,
            title = { Text(stringResource(R.string.history_delete_title)) },
            text = { Text(session.title + "\n\n" + stringResource(R.string.history_delete_body)) },
            confirmButton = { TextButton(onClick = { viewModel.deleteSession(session.id); sessionToDelete = null }) { Text(stringResource(R.string.history_delete_action), color = SemanticError) } },
            dismissButton = { TextButton(onClick = { sessionToDelete = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
    renameTarget?.let { session ->
        AlertDialog(
            onDismissRequest = { renameTarget = null }, containerColor = AiriTheme.surface,
            title = { Text(stringResource(R.string.history_rename_title)) },
            text = { OutlinedTextField(value = renameDraft, onValueChange = { renameDraft = it.take(80) }, singleLine = true, label = { Text(stringResource(R.string.rename_chat_hint)) }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { viewModel.renameSession(session.id, renameDraft); renameTarget = null }) { Text(stringResource(R.string.rename_chat)) } },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

/**
 * Search and new conversation share one line, within thumb reach. Sizes and surfaces follow
 * the chat composer: 44 dp controls, the accent-bordered round button and 20-22 dp icons.
 */
@Composable
private fun HistoryBottomBar(query: String, onQueryChange: (String) -> Unit, onNewChat: () -> Unit) {
    val newChatLabel = stringResource(R.string.history_new_chat)
    val searchLabel = stringResource(R.string.history_search_hint)
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .heightIn(min = 44.dp)
                .clip(AIRIShapes.pill)
                .background(AiriTheme.surfaceVariant)
                .border(1.dp, AiriTheme.outline.copy(alpha = 0.55f), AIRIShapes.pill)
                .padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(color = AiriTheme.onBackground, fontSize = 14.sp, textDirection = TextDirection.Content),
                cursorBrush = SolidColor(CosmicAccent),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { contentDescription = searchLabel },
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(searchLabel, color = AiriTheme.onSurfaceVariant.copy(.6f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        field()
                    }
                },
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.history_search_clear), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }
        Box(
            Modifier.size(44.dp)
                .shadow(4.dp, CircleShape, ambientColor = CosmicAccent.copy(alpha = 0.28f), spotColor = CosmicAccent.copy(alpha = 0.24f))
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(CosmicAccent.copy(alpha = 0.24f), AiriTheme.surface)))
                .border(1.dp, CosmicAccent.copy(alpha = 0.42f), CircleShape)
                .clickable(role = Role.Button, onClick = onNewChat),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Edit, newChatLabel, tint = AiriTheme.onBackground.copy(alpha = 0.7f), modifier = Modifier.size(24.dp))
        }
    }
}

private fun sectionTitle(section: HistoryListPolicy.Section): Int = when (section) {
    HistoryListPolicy.Section.PINNED -> R.string.history_pinned
    HistoryListPolicy.Section.TODAY -> R.string.history_section_today
    HistoryListPolicy.Section.YESTERDAY -> R.string.history_section_yesterday
    HistoryListPolicy.Section.LAST_7_DAYS -> R.string.history_section_week
    HistoryListPolicy.Section.LAST_30_DAYS -> R.string.history_section_month
    HistoryListPolicy.Section.OLDER -> R.string.history_section_older
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun HistorySessionItem(
    session: ChatSessionSummary,
    section: HistoryListPolicy.Section,
    icon: ImageVector,
    isCurrent: Boolean,
    isArchived: Boolean,
    isFavorite: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onPin: () -> Unit,
    onFavorite: () -> Unit,
    onArchive: () -> Unit,
    onShare: () -> Unit,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    // The section header already says the day, so recent rows only need the time.
    val stamp = remember(session.updatedAt, section) {
        val date = Date(session.updatedAt)
        when (section) {
            HistoryListPolicy.Section.TODAY, HistoryListPolicy.Section.YESTERDAY ->
                android.text.format.DateFormat.getTimeFormat(context).format(date)
            else -> android.text.format.DateFormat.getMediumDateFormat(context).format(date)
        }
    }
    val preview = remember(session.lastMessage) { HistoryListPolicy.preview(session.lastMessage.orEmpty()) }
    // Each line follows its own first strong character, so mixed Arabic/English truncates correctly.
    val contentDirection = LocalTextStyle.current.copy(textDirection = TextDirection.Content)

    Row(
        Modifier.fillMaxWidth()
            .clip(AIRIShapes.md)
            .background(if (isCurrent) CosmicAccent.copy(alpha = 0.14f) else Color.Transparent)
            .combinedClickable(onClick = onSelect, onLongClick = { menu = true })
            .semantics { selected = isCurrent }
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (isCurrent) CosmicAccent else AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                session.title.ifBlank { stringResource(R.string.history_new_chat) },
                style = contentDirection, color = AiriTheme.onBackground, fontSize = 15.sp,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                preview.ifBlank { stringResource(R.string.history_no_messages) },
                style = contentDirection, color = AiriTheme.onSurfaceVariant.copy(.65f), fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (session.isPinned) Icon(Icons.Outlined.PushPin, stringResource(R.string.history_pinned), tint = CosmicAccent, modifier = Modifier.size(14.dp))
                if (isFavorite) Icon(Icons.Filled.Star, stringResource(R.string.history_favorite), tint = CosmicAccent, modifier = Modifier.size(14.dp))
                Text(stamp, color = AiriTheme.onSurfaceVariant.copy(.55f), fontSize = 11.sp)
            }
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Outlined.MoreVert, stringResource(R.string.history_actions), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                HistoryMenuItem(Icons.Outlined.PushPin, stringResource(if (session.isPinned) R.string.unpin_chat else R.string.pin_chat)) { menu = false; onPin() }
                HistoryMenuItem(Icons.Outlined.Edit, stringResource(R.string.history_label)) { menu = false; onRename() }
                HistoryMenuItem(
                    if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    stringResource(if (isFavorite) R.string.history_remove_favorite else R.string.history_add_favorite),
                ) { menu = false; onFavorite() }
                HistoryMenuItem(Icons.Outlined.Share, stringResource(R.string.history_share)) { menu = false; onShare() }
                HistoryMenuItem(
                    if (isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                    stringResource(if (isArchived) R.string.history_unarchive else R.string.history_archive),
                ) { menu = false; onArchive() }
                HorizontalDivider()
                HistoryMenuItem(Icons.Outlined.DeleteOutline, stringResource(R.string.history_delete_action), SemanticError) { menu = false; onDelete() }
            }
        }
    }
}

@Composable
private fun HistoryMenuItem(icon: ImageVector, label: String, tint: Color = AiriTheme.onSurfaceVariant, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, color = if (tint == SemanticError) SemanticError else AiriTheme.onBackground) },
        leadingIcon = { Icon(icon, null, tint = tint) },
        onClick = onClick,
    )
}

fun historySessionIcon(key: String): ImageVector = when (key) {
    "greeting" -> Icons.Outlined.ChatBubbleOutline
    "image" -> Icons.Outlined.Image
    "code" -> Icons.Outlined.Code
    "mail" -> Icons.Outlined.MailOutline
    "terminal" -> Icons.Outlined.Terminal
    "bug" -> Icons.Outlined.BugReport
    "document" -> Icons.Outlined.Description
    "calendar" -> Icons.Outlined.CalendarMonth
    "language" -> Icons.Outlined.Language
    "search" -> Icons.Outlined.Search
    "memory" -> Icons.Outlined.Psychology
    else -> Icons.Outlined.Forum
}

internal fun shareSession(context: Context, session: ChatSessionSummary, chooserTitle: String) {
    val intent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "${session.title}\n\n${session.lastMessage.orEmpty()}") }
    context.startActivity(Intent.createChooser(intent, chooserTitle))
}
