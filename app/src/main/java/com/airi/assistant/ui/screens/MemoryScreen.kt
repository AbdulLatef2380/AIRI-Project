package com.airi.assistant.ui.screens

import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.airi.assistant.R
import com.airi.assistant.memory.entity.ChatMessage  // Long id, non-nullable
import com.airi.assistant.ui.theme.*
import com.airi.assistant.ui.viewmodel.ChatViewModel
import com.airi.assistant.core.ServiceLocator
import java.text.SimpleDateFormat
import java.util.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryScreen(
    viewModel: ChatViewModel,
    onBack:    () -> Unit
) {
    val memoryMessages by viewModel.memoryEntries.collectAsState()
    val memoryCount    by viewModel.memoryCount.collectAsState()
    var showConfirm    by remember { mutableStateOf(false) }
    var deleteCandidate by remember { mutableStateOf<ChatMessage?>(null) }
    var editCandidate  by remember { mutableStateOf<ChatMessage?>(null) }
    var editDraft      by remember { mutableStateOf("") }
    var searchQuery    by remember { mutableStateOf("") }
    var showSearch     by remember { mutableStateOf(false) }
    var showKnowledgeDialog by remember { mutableStateOf(false) }
    var selectedKnowledge by remember { mutableStateOf<com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProfile?>(null) }
    var editingKnowledge by remember { mutableStateOf<com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProfile?>(null) }
    var deletingKnowledge by remember { mutableStateOf<com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProfile?>(null) }
    var selectedProposal by remember { mutableStateOf<com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProposal?>(null) }
    var dismissedProposalIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val knowledgeManager = remember { ServiceLocator.projectKnowledgeManager }
    val knowledgeProfiles by knowledgeManager.profiles.collectAsState()
    val pendingProposals = knowledgeManager.pendingKnowledgeProposals().filterNot { it.id in dismissedProposalIds }
    val context        = LocalContext.current
    val snackbarHost   = remember { SnackbarHostState() }
    val listState      = rememberLazyListState()
    val scope          = rememberCoroutineScope()

    LaunchedEffect(Unit) { viewModel.loadMemoryEntries() }

    val displayMessages = remember(memoryMessages, searchQuery) {
        if (searchQuery.isBlank()) memoryMessages
        else memoryMessages.filter {
            it.content.contains(searchQuery, ignoreCase = true)
        }
    }

    // Clear confirmation
    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            containerColor   = AiriTheme.surface,
            shape            = AIRIShapes.xl,
            icon             = { Icon(Icons.Outlined.DeleteSweep, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(28.dp)) },
            title = { Text(stringResource(R.string.memory_clear_confirm_title), color = AiriTheme.onBackground, fontWeight = FontWeight.Bold) },
            text  = { Text(stringResource(R.string.memory_clear_dialog_body), color = AiriTheme.onSurfaceVariant, lineHeight = 20.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirm = false
                        scope.launch {
                            viewModel.clearMemory()
                                .onSuccess {
                                    snackbarHost.showSnackbar(context.getString(R.string.memory_cleared_snack))
                                }
                                .onFailure {
                                    snackbarHost.showSnackbar(context.getString(R.string.memory_clear_failed_snack))
                                }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticError),
                    shape  = AIRIShapes.md
                ) { Text(stringResource(R.string.memory_clear_button), fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            }
        )
    }

    deleteCandidate?.let { candidate ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            containerColor = AiriTheme.surface,
            shape = AIRIShapes.xl,
            icon = { Icon(Icons.Outlined.Delete, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(28.dp)) },
            title = { Text(stringResource(R.string.memory_delete_title), color = AiriTheme.onBackground, fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.memory_delete_body), color = AiriTheme.onSurfaceVariant, lineHeight = 20.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            val removed = runCatching { viewModel.deleteMemoryEntry(candidate.id) }.getOrDefault(false)
                            deleteCandidate = null
                            snackbarHost.showSnackbar(
                                context.getString(
                                    if (removed) R.string.memory_deleted_snack else R.string.memory_delete_failed
                                )
                            )
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticError),
                    shape = AIRIShapes.md
                ) { Text(stringResource(R.string.memory_delete_button), fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            }
        )
    }

    editCandidate?.let { candidate ->
        AlertDialog(
            onDismissRequest = { editCandidate = null },
            containerColor = AiriTheme.surface,
            shape = AIRIShapes.xl,
            icon = { Icon(Icons.Outlined.Edit, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(28.dp)) },
            title = { Text(stringResource(R.string.memory_edit_title), color = AiriTheme.onBackground, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = editDraft,
                    onValueChange = { editDraft = it },
                    label = { Text(stringResource(R.string.memory_edit_content_label)) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 8,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CosmicAccent,
                        unfocusedBorderColor = AiriTheme.outline,
                        focusedTextColor = AiriTheme.onSurface,
                        unfocusedTextColor = AiriTheme.onSurface
                    )
                )
            },
            confirmButton = {
                Button(
                    enabled = editDraft.isNotBlank(),
                    onClick = {
                        scope.launch {
                            val updated = runCatching {
                                viewModel.editMemoryEntry(candidate.id, editDraft)
                            }.getOrDefault(false)
                            if (updated) editCandidate = null
                            snackbarHost.showSnackbar(
                                context.getString(
                                    if (updated) R.string.memory_edited_snack else R.string.memory_edit_failed
                                )
                            )
                        }
                    },
                    shape = AIRIShapes.md
                ) { Text(stringResource(R.string.memory_edit_save), fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { editCandidate = null }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            }
        )
    }

    if (showKnowledgeDialog) {
        KnowledgeProfilesDialog(knowledgeProfiles, pendingProposals, { showKnowledgeDialog = false },
            { profile -> showKnowledgeDialog = false; selectedKnowledge = profile },
            { proposal -> showKnowledgeDialog = false; selectedProposal = proposal },
            { name, usage, content, privacyLevel -> knowledgeManager.createKnowledge(name, usage, content, privacyLevel) != null },
            { id, active -> knowledgeManager.setKnowledgeActive(id, active) })
    }
    selectedProposal?.let { proposal ->
        KnowledgeProposalDialog(
            proposal = proposal,
            onDismiss = { selectedProposal = null },
            onReject = {
                knowledgeManager.rejectKnowledgeProposal(proposal.id)
                dismissedProposalIds = dismissedProposalIds + proposal.id
                selectedProposal = null
            },
            onAccept = { name, usage, content ->
                val saved = knowledgeManager.createKnowledge(name, usage, content)?.also {
                    knowledgeManager.resolveKnowledgeProposal(proposal.id)
                } != null
                if (saved) selectedProposal = null
                saved
            }
        )
    }
    selectedKnowledge?.let { profile ->
        KnowledgeProfileDetailDialog(
            profile = knowledgeProfiles.firstOrNull { it.id == profile.id } ?: profile,
            onDismiss = { selectedKnowledge = null },
            onToggle = { id, active -> knowledgeManager.setKnowledgeActive(id, active) },
            onEdit = { current -> selectedKnowledge = null; editingKnowledge = current },
            onDelete = { current -> selectedKnowledge = null; deletingKnowledge = current }
        )
    }
    editingKnowledge?.let { profile ->
        KnowledgeProfileEditorDialog(
            profile = profile,
            onDismiss = { editingKnowledge = null },
            onSave = { id, name, usage, content, privacyLevel ->
                val saved = knowledgeManager.updateKnowledge(id, name, usage, content, privacyLevel) != null
                if (saved) editingKnowledge = null
                saved
            }
        )
    }
    deletingKnowledge?.let { profile ->
        var deleteFailed by remember(profile.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { deletingKnowledge = null },
            containerColor = AiriTheme.surface,
            title = { Text(stringResource(R.string.knowledge_delete_title), color = AiriTheme.onSurface, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.knowledge_delete_message, profile.name), color = AiriTheme.onSurfaceVariant)
                    if (deleteFailed) Text("تعذر حذف المعرفة من التخزين المحلي. أعد المحاولة.", color = SemanticError, fontSize = 13.sp)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        deleteFailed = !knowledgeManager.deleteKnowledge(profile.id)
                        if (!deleteFailed) deletingKnowledge = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticError)
                ) { Text(stringResource(R.string.knowledge_delete)) }
            },
            dismissButton = { TextButton(onClick = { deletingKnowledge = null }) { Text(stringResource(R.string.knowledge_cancel)) } }
        )
    }

    Scaffold(
        containerColor = AiriTheme.background,
        snackbarHost   = { SnackbarHost(snackbarHost) },
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = AiriTheme.background),
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = AiriTheme.onBackground)
                        }
                    },
                    title = {
                        Column {
                            Text(stringResource(R.string.memory_title), fontWeight = FontWeight.Bold, color = AiriTheme.onBackground)
                            if (memoryCount > 0) {
                                Text(
                                    stringResource(R.string.memory_stored_count, memoryCount),
                                    fontSize = 11.sp,
                                    color    = CosmicAccent.copy(0.75f)
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { showKnowledgeDialog = true }) {
                            Icon(Icons.Outlined.MenuBook, "Knowledge", tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { showSearch = !showSearch; if (!showSearch) searchQuery = "" }) {
                            Icon(
                                if (showSearch) Icons.Outlined.SearchOff else Icons.Outlined.Search,
                                null,
                                tint = AiriTheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        if (memoryCount > 0) {
                            IconButton(onClick = { showConfirm = true }) {
                                Icon(Icons.Outlined.DeleteSweep, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                )
                // Inline search bar
                AnimatedVisibility(showSearch, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    SearchBar(
                        query    = searchQuery,
                        onChange = { searchQuery = it },
                        onClear  = { searchQuery = "" },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
                Divider(color = AiriTheme.outline)
            }
        }
    ) { padding ->
        if (memoryMessages.isEmpty()) {
            // Empty state
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val pulse = rememberInfiniteTransition(label = "mem_pulse")
                    val alpha by pulse.animateFloat(
                        0.12f, 0.28f,
                        infiniteRepeatable(tween(1800), RepeatMode.Reverse),
                        label = "mem_alpha"
                    )
                    Box(
                        modifier = Modifier.size(72.dp).clip(CircleShape)
                            .background(Brush.radialGradient(listOf(CosmicAccent.copy(alpha), Color.Transparent))),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.Psychology, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
                    }
                    Text(stringResource(R.string.memory_empty_title), fontSize = 16.sp, fontWeight = FontWeight.Medium, color = AiriTheme.onBackground)
                    Text(stringResource(R.string.memory_empty_subtitle), fontSize = 13.sp, color = AiriTheme.onSurfaceVariant)
                }
            }
        } else if (displayMessages.isEmpty() && searchQuery.isNotBlank()) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.SearchOff, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                    Text(stringResource(R.string.memory_search_no_results, searchQuery), fontSize = 13.sp, color = AiriTheme.onSurfaceVariant)
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    // Summary bar
                    Surface(
                        shape = AIRIShapes.md,
                        color = CosmicAccent.copy(0.08f),
                        border = BorderStroke(0.5.dp, CosmicAccent.copy(0.18f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.Psychology, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            Text(
                                stringResource(R.string.memory_admission_summary),
                                fontSize = 12.sp,
                                color = AiriTheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(shape = CircleShape, color = CosmicAccent.copy(0.18f)) {
                                Text(
                                    "${displayMessages.size}",
                                    fontSize = 11.sp,
                                    color = CosmicAccent,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
                items(displayMessages, key = { it.id }) { msg ->
                    MemoryEntryCard(
                        msg = msg,
                        searchQuery = searchQuery,
                        onEdit = if (msg.isMemory) ({
                            editCandidate = msg
                            editDraft = msg.content
                        }) else null,
                        onDelete = if (msg.isMemory) ({ deleteCandidate = msg }) else null
                    )
                }
            }
        }
    }
}

@Composable
private fun MemoryEntryCard(
    msg: ChatMessage,
    searchQuery: String,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?
) {
    val isUser  = msg.role == "user"
    val timeStr = remember(msg.timestamp) {
        SimpleDateFormat("dd MMM · HH:mm", Locale.getDefault()).format(Date(msg.timestamp))
    }

    Surface(
        shape  = AIRIShapes.md,
        color  = AiriTheme.surfaceVariant,
        border = BorderStroke(0.5.dp, AiriTheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier.size(22.dp).clip(CircleShape)
                        .background(if (isUser) CosmicAccent.copy(0.20f) else AiriTheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (isUser) "U" else "A",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isUser) CosmicAccent else AiriTheme.onSurfaceVariant
                    )
                }
                Text(
                        if (isUser) stringResource(R.string.memory_role_user) else stringResource(R.string.memory_role_assistant),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isUser) CosmicAccent else AiriTheme.onBackground
                )
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = if (msg.isMemory) CosmicAccent.copy(alpha = 0.14f) else AiriTheme.surfaceVariant
                ) {
                    Text(
                        if (msg.isMemory) stringResource(R.string.memory_badge_long_term) else stringResource(R.string.memory_badge_context),
                        fontSize = 9.sp,
                        color = if (msg.isMemory) CosmicAccent else AiriTheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(timeStr, fontSize = 10.sp, color = AiriTheme.onSurfaceVariant.copy(0.55f))
                if (onEdit != null) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Edit,
                            contentDescription = stringResource(R.string.memory_edit_title),
                            tint = AiriTheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (onDelete != null) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Delete,
                            contentDescription = stringResource(R.string.memory_delete_button),
                            tint = AiriTheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Text(
                msg.content,
                fontSize  = 13.sp,
                color     = AiriTheme.onBackground.copy(0.82f),
                maxLines  = 4,
                overflow  = TextOverflow.Ellipsis,
                lineHeight = 18.sp
            )
            if (msg.isMemory) {
                val provenance = msg.provenance.ifBlank { msg.memorySource.replace('_', ' ').lowercase() }
                val confidencePercent = (msg.confidence.coerceIn(0f, 1f) * 100).toInt()
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        stringResource(R.string.memory_why_saved),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CosmicAccent
                    )
                    Text(
                        provenance,
                        fontSize = 11.sp,
                        color = AiriTheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        stringResource(
                            R.string.memory_scope_confidence,
                            msg.memoryScope.lowercase(),
                            confidencePercent
                        ),
                        fontSize = 10.sp,
                        color = AiriTheme.onSurfaceVariant.copy(alpha = 0.72f)
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchBar(
    query:    String,
    onChange: (String) -> Unit,
    onClear:  () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape  = AIRIShapes.md,
        color  = AiriTheme.surfaceVariant,
        border = BorderStroke(0.5.dp, if (query.isNotBlank()) CosmicAccent.copy(0.35f) else AiriTheme.outline),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Outlined.Search, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            androidx.compose.foundation.text.BasicTextField(
                value         = query,
                onValueChange = onChange,
                singleLine    = true,
                modifier      = Modifier.weight(1f),
                textStyle     = androidx.compose.ui.text.TextStyle(
                    color    = AiriTheme.onBackground,
                    fontSize = 13.sp
                ),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(CosmicAccent),
                decorationBox = { inner ->
                    if (query.isEmpty()) Text(stringResource(R.string.memory_search_hint), color = AiriTheme.outline, fontSize = 13.sp)
                    inner()
                }
            )
            if (query.isNotBlank()) {
                IconButton(onClick = onClear, modifier = Modifier.size(20.dp)) {
                    Icon(Icons.Outlined.Close, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}


@Composable
private fun KnowledgeProfilesDialog(
    profiles: List<com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProfile>,
    proposals: List<com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProposal>,
    onDismiss: () -> Unit,
    onOpen: (com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProfile) -> Unit,
    onOpenProposal: (com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProposal) -> Unit,
    onCreate: (String, String, String, Int) -> Boolean,
    onToggle: (String, Boolean) -> Unit
) {
    var creating by remember { mutableStateOf(profiles.isEmpty()) }
    var name by remember { mutableStateOf("") }
    var usage by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var allowCloudContext by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = AiriTheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "رجوع", tint = AiriTheme.onBackground) }
                    Text(stringResource(R.string.knowledge_title), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = AiriTheme.onBackground, modifier = Modifier.weight(1f))
                    IconButton(onClick = { creating = true }) { Icon(Icons.Outlined.Add, "إضافة معرفة", tint = AiriTheme.onSurfaceVariant) }
                }
                Divider(color = AiriTheme.outline)
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Surface(
                            shape = AIRIShapes.lg,
                            color = AiriTheme.surfaceVariant,
                            border = BorderStroke(.5.dp, AiriTheme.outline),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "ملفات المشروع المفهرسة تبقى محلية في هذا الإصدار ولا تُرسل لمزود سحابي. لاستخدامها اختر التنفيذ المحلي؛ مشاركة ملفات المشروع سحابيًا غير متاحة بعد.",
                                color = AiriTheme.onSurfaceVariant,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                    items(proposals, key = { "proposal:${it.id}" }) { proposal ->
                        Surface(
                            onClick = { onOpenProposal(proposal) },
                            shape = AIRIShapes.xl,
                            color = CosmicAccent.copy(alpha = .10f),
                            border = BorderStroke(1.dp, CosmicAccent.copy(alpha = .55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Lightbulb, null, tint = AiriTheme.onSurfaceVariant)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.knowledge_proposed), color = CosmicAccent, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text(stringResource(R.string.knowledge_pending), color = CosmicAccent, fontSize = 12.sp)
                                }
                                Text(proposal.name, color = AiriTheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                Text(proposal.usage, color = AiriTheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Text(stringResource(R.string.knowledge_review_hint), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                            }
                        }
                    }
                    items(profiles, key = { it.id }) { profile ->
                        Surface(onClick = { onOpen(profile) }, shape = AIRIShapes.xl, color = AiriTheme.surface, border = BorderStroke(.5.dp, if (profile.active) CosmicAccent.copy(.28f) else AiriTheme.outline), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(9.dp).clip(CircleShape).background(if (profile.active) CosmicAccent else AiriTheme.outline))
                                    Spacer(Modifier.width(8.dp)); Text(profile.name, color = AiriTheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                    Text(if (profile.active) "مفعل" else "معطل", color = if (profile.active) CosmicAccent else AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                                }
                                Text(profile.usage, color = AiriTheme.onSurfaceVariant, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(if (profile.privacyLevel <= CLOUD_CONTEXT_PRIVACY_LEVEL) "مصرح بإدراجها في سياق النموذج السحابي" else "محلية على الجهاز فقط", color = AiriTheme.onSurfaceVariant, fontSize = 11.sp)
                                Divider(color = AiriTheme.outline.copy(.6f))
                                Text(profile.content, color = AiriTheme.onBackground.copy(.78f), fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.knowledge_use), color = AiriTheme.onSurfaceVariant, fontSize = 11.sp); Spacer(Modifier.width(8.dp)); Switch(profile.active, { onToggle(profile.id, it) })
                                }
                            }
                        }
                    }
                    if (creating) item {
                        if (saveFailed) Text("تعذر حفظ المعرفة على الجهاز. تحقق من مساحة التخزين ثم أعد المحاولة.", color = SemanticError, fontSize = 13.sp)
                        KnowledgePrivacyControl(allowCloudContext, { allowCloudContext = it })
                        KnowledgeEditorFields("معرفة جديدة", name, usage, content, { name = it }, { usage = it }, { content = it }) {
                            if (name.isNotBlank() && usage.isNotBlank() && content.isNotBlank()) {
                                val saved = onCreate(name, usage, content, if (allowCloudContext) CLOUD_CONTEXT_PRIVACY_LEVEL else PRIVATE_PROFILE_PRIVACY_LEVEL)
                                saveFailed = !saved
                                if (saved) { name = ""; usage = ""; content = ""; allowCloudContext = false; creating = false }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KnowledgeProposalDialog(
    proposal: com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProposal,
    onDismiss: () -> Unit,
    onReject: () -> Unit,
    onAccept: (String, String, String) -> Boolean
) {
    var editing by remember(proposal.id) { mutableStateOf(false) }
    var name by remember(proposal.id) { mutableStateOf(proposal.name) }
    var usage by remember(proposal.id) { mutableStateOf(proposal.usage) }
    var content by remember(proposal.id) { mutableStateOf(proposal.content) }
    var saveFailed by remember(proposal.id) { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = AiriTheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "إغلاق", tint = AiriTheme.onBackground) }
                    Text(stringResource(R.string.knowledge_proposed), color = AiriTheme.onBackground, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { editing = !editing }) { Icon(Icons.Outlined.Edit, "تعديل", tint = AiriTheme.onSurfaceVariant) }
                }
                Divider(color = AiriTheme.outline)
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Surface(shape = AIRIShapes.xl, color = CosmicAccent.copy(alpha = .10f), border = BorderStroke(1.dp, CosmicAccent.copy(alpha = .55f)), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Schedule, null, tint = AiriTheme.onSurfaceVariant)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.knowledge_waiting_acceptance), color = SemanticWarn, fontWeight = FontWeight.Bold)
                            }
                            Text(stringResource(R.string.knowledge_rag_note), color = AiriTheme.onSurfaceVariant, fontSize = 13.sp)
                        }
                    }
                    if (editing) {
                        KnowledgeField("اسم المعرفة", name, { name = it }, "اسم واضح")
                        KnowledgeField("تستخدم عندما...", usage, { usage = it }, "متى يحتاجها AIRI؟")
                        KnowledgeField("المحتوى", content, { content = it }, "المحتوى", 8)
                    } else {
                        Text(name, color = AiriTheme.onSurface, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                        KnowledgeDetailBlock("تستخدم عندما...", usage)
                        KnowledgeDetailBlock("المحتوى", content)
                    }
                    Text(stringResource(R.string.knowledge_before_decision), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                    if (saveFailed) Text("تعذر حفظ المعرفة على الجهاز. المقترح ما زال قيد المراجعة.", color = SemanticError, fontSize = 13.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = onReject, modifier = Modifier.weight(1f), shape = AIRIShapes.md) { Text(stringResource(R.string.knowledge_dismiss)) }
                        Button(
                            onClick = { if (name.isNotBlank() && usage.isNotBlank() && content.isNotBlank()) saveFailed = !onAccept(name.trim(), usage.trim(), content.trim()) },
                            enabled = name.isNotBlank() && usage.isNotBlank() && content.isNotBlank(),
                            modifier = Modifier.weight(1f), shape = AIRIShapes.md,
                            colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent)
                        ) { Text(stringResource(R.string.knowledge_accept_add)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun KnowledgeProfileDetailDialog(
    profile: com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProfile,
    onDismiss: () -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onEdit: (com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProfile) -> Unit,
    onDelete: (com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProfile) -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = AiriTheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "رجوع", tint = AiriTheme.onBackground) }
                    Text(profile.name, color = AiriTheme.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box {
                        IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, "المزيد", tint = AiriTheme.onBackground) }
                        DropdownMenu(menuOpen, { menuOpen = false }, modifier = Modifier.background(AiriTheme.surface)) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.knowledge_edit)) },
                                leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                onClick = { menuOpen = false; onEdit(profile) }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.knowledge_delete), color = SemanticError) },
                                leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = AiriTheme.onSurfaceVariant) },
                                onClick = { menuOpen = false; onDelete(profile) }
                            )
                        }
                    }
                }
                Divider(color = AiriTheme.outline)
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    KnowledgeDetailBlock("استخدام المعرفة", if (profile.privacyLevel <= CLOUD_CONTEXT_PRIVACY_LEVEL) "يمكن إدراج هذه المعرفة في الطلبات المرسلة إلى نموذج سحابي عند تفعيلها." else "تبقى هذه المعرفة محلية ولا تُدرج في سياق النماذج السحابية.")
                    KnowledgeDetailBlock("تستخدم عندما...", profile.usage)
                    KnowledgeDetailBlock("المحتوى", profile.content)
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = { onToggle(profile.id, !profile.active) }, modifier = Modifier.fillMaxWidth().padding(20.dp), colors = ButtonDefaults.buttonColors(containerColor = if (profile.active) AiriTheme.surfaceVariant else CosmicAccent, contentColor = if (profile.active) SemanticError else CosmicOnAccent), shape = AIRIShapes.lg) { Text(if (profile.active) "تعطيل المعرفة" else "تفعيل المعرفة", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun KnowledgeDetailBlock(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, color = AiriTheme.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Surface(shape = AIRIShapes.lg, color = AiriTheme.surface, border = BorderStroke(.5.dp, AiriTheme.outline), modifier = Modifier.fillMaxWidth()) { Text(value, color = AiriTheme.onSurface, fontSize = 15.sp, lineHeight = 23.sp, modifier = Modifier.padding(16.dp)) }
    }
}

@Composable
private fun KnowledgeEditorFields(title: String, name: String, usage: String, content: String, onName: (String) -> Unit, onUsage: (String) -> Unit, onContent: (String) -> Unit, onSave: () -> Unit) {
    Surface(shape = AIRIShapes.xl, color = AiriTheme.surfaceVariant, border = BorderStroke(1.dp, CosmicAccent.copy(.3f)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = AiriTheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            KnowledgeField("اسم المعرفة", name, onName, "اسم واضح وقابل للبحث")
            KnowledgeField("تستخدم عندما...", usage, onUsage, "متى يحتاجها AIRI؟")
            KnowledgeField("المحتوى", content, onContent, "اكتب المعرفة هنا", 5)
            Button(onClick = onSave, enabled = name.isNotBlank() && usage.isNotBlank() && content.isNotBlank(), modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent), shape = AIRIShapes.md) { Text(stringResource(R.string.knowledge_save), fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun KnowledgeProfileEditorDialog(profile: com.airi.assistant.knowledge.ProjectKnowledgeManager.KnowledgeProfile, onDismiss: () -> Unit, onSave: (String, String, String, String, Int) -> Boolean) {
    var name by remember(profile.id) { mutableStateOf(profile.name) }
    var usage by remember(profile.id) { mutableStateOf(profile.usage) }
    var content by remember(profile.id) { mutableStateOf(profile.content) }
    var allowCloudContext by remember(profile.id) { mutableStateOf(profile.privacyLevel <= CLOUD_CONTEXT_PRIVACY_LEVEL) }
    var saveFailed by remember(profile.id) { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = AiriTheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "إلغاء", tint = AiriTheme.onBackground) }
                    Text(stringResource(R.string.knowledge_edit_title), color = AiriTheme.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { if (name.isNotBlank() && usage.isNotBlank() && content.isNotBlank()) saveFailed = !onSave(profile.id, name, usage, content, if (allowCloudContext) CLOUD_CONTEXT_PRIVACY_LEVEL else PRIVATE_PROFILE_PRIVACY_LEVEL) }) { Text(stringResource(R.string.knowledge_save), color = CosmicAccent, fontWeight = FontWeight.Bold) }
                }
                Divider(color = AiriTheme.outline)
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (saveFailed) Text("تعذر حفظ التغييرات على الجهاز. أعد المحاولة بعد التحقق من التخزين.", color = SemanticError, fontSize = 13.sp)
                    KnowledgePrivacyControl(allowCloudContext, { allowCloudContext = it })
                    KnowledgeField("اسم المعرفة", name, { name = it }, "اسم واضح")
                    KnowledgeField("تستخدم عندما...", usage, { usage = it }, "اشرح الحالة المناسبة")
                    KnowledgeField("المحتوى", content, { content = it }, "محتوى المعرفة", 10)
                }
            }
        }
    }
}

@Composable
private fun KnowledgeField(label: String, value: String, onChange: (String) -> Unit, hint: String, minLines: Int = 2) {
    OutlinedTextField(value, onChange, label = { Text(label) }, placeholder = { Text(hint, color = AiriTheme.outline) }, modifier = Modifier.fillMaxWidth(), minLines = minLines, maxLines = if (minLines > 4) 16 else 4, shape = AIRIShapes.md, colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = CosmicAccent, unfocusedBorderColor = AiriTheme.outline, focusedLabelColor = CosmicAccent, focusedTextColor = AiriTheme.onSurface, unfocusedTextColor = AiriTheme.onSurface, cursorColor = CosmicAccent))
}

@Composable
private fun KnowledgePrivacyControl(allowCloudContext: Boolean, onChange: (Boolean) -> Unit) {
    Surface(shape = AIRIShapes.lg, color = AiriTheme.surface, border = BorderStroke(.5.dp, AiriTheme.outline), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("السماح بالسياق السحابي", color = AiriTheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text(if (allowCloudContext) "قد تُرسل هذه المعرفة إلى مزود النموذج عند استخدامها." else "الخيار الآمن: تبقى على هذا الجهاز ولا تُرسل للنموذج السحابي.", color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            }
            Switch(checked = allowCloudContext, onCheckedChange = onChange)
        }
    }
}

private const val CLOUD_CONTEXT_PRIVACY_LEVEL = 1
private const val PRIVATE_PROFILE_PRIVACY_LEVEL = 3
