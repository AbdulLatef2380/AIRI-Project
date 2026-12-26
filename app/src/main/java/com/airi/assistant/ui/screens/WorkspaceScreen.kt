package com.airi.assistant.ui.screens

import com.airi.assistant.ui.components.rememberConfirmAction
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.workspace.ArtifactManager
import com.airi.assistant.workspace.WorkspaceRuntime
import com.airi.assistant.ui.AiriRoute
import com.airi.assistant.ui.theme.*
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.components.AttachmentPresentationCapabilities
import com.airi.assistant.ui.components.UnifiedAttachmentItemCard
import com.airi.assistant.ui.components.toAttachmentPresentationItem
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R

/**
 * WorkspaceScreen — Claude Artifacts / Replit-style workspace UI.
 *
 * Shows:
 *  - Active workspace sessions (tabs)
 *  - Generated artifacts per session (cards with preview)
 *  - Quick artifact creation
 *  - Workspace management (create / close)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    onBack: () -> Unit,
    onOpenChat: () -> Unit = {},
    onNavigate: (String) -> Unit = {}
) {
    val askConfirm = rememberConfirmAction()
    val workspaceRuntime = ServiceLocator.workspaceRuntime
    val artifactManager  = ServiceLocator.artifactManager
    val projectFileManager = ServiceLocator.projectFileManager
    val taskManager      = ServiceLocator.durableTaskManager
    val scope            = rememberCoroutineScope()

    val sessions       by workspaceRuntime.allSessions.collectAsStateWithLifecycle()
    val activeSession  by workspaceRuntime.activeSession.collectAsStateWithLifecycle()
    val allArtifacts   by artifactManager.allArtifacts.collectAsStateWithLifecycle()
    val allProjectFiles by projectFileManager.files.collectAsStateWithLifecycle()
    val allTasks       by taskManager.tasks.collectAsStateWithLifecycle()
    val artifacts      = remember(allArtifacts, activeSession) {
        activeSession?.let { artifactManager.forSession(it.sessionId) } ?: emptyList()
    }
    val activeContext   = remember(activeSession, allArtifacts, allProjectFiles, allTasks) {
        workspaceRuntime.contextForActive()
    }

    var showNewWorkspace   by remember { mutableStateOf(false) }
    var newWorkspaceName   by remember { mutableStateOf("") }
    var selectedArtifactId by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.workspace_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground)
                        if (sessions.isNotEmpty()) {
                            Box(modifier = Modifier.clip(CircleShape).background(CosmicAccent.copy(0.18f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                                Text("${sessions.size}", fontSize = 11.sp, color = CosmicAccent)
                            }
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = AiriTheme.onBackground) } },
                actions = {
                    IconButton(onClick = onOpenChat) { Icon(Icons.Outlined.Chat, null, tint = AiriTheme.onBackground.copy(0.7f)) }
                    IconButton(onClick = { showNewWorkspace = true }) { Icon(Icons.Outlined.Add, null, tint = AiriTheme.onSurfaceVariant) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        },
        containerColor = AiriTheme.background
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (sessions.isEmpty()) {
                WorkspaceEmptyState { showNewWorkspace = true }
            } else {
                // Horizontal session tabs
                LazyRow(
                    modifier              = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(sessions, key = { it.sessionId }) { session ->
                        val isActive = session.sessionId == activeSession?.sessionId
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(AIRIShapes.sm)
                                .background(if (isActive) CosmicAccent.copy(0.18f) else AiriTheme.surfaceVariant)
                                .border(0.5.dp, if (isActive) CosmicAccent.copy(0.4f) else AiriTheme.outline, AIRIShapes.sm)
                                .clickable { workspaceRuntime.setActive(session.sessionId) }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text(session.name.take(20), fontSize = 13.sp, color = if (isActive) CosmicAccent else AiriTheme.onSurface.copy(0.7f))
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Outlined.Close, null, tint = AiriTheme.onBackground.copy(0.3f),
                                modifier = Modifier.size(12.dp).clickable { workspaceRuntime.closeSession(session.sessionId) })
                        }
                    }
                }

                Divider(color = AiriTheme.outline, modifier = Modifier.padding(horizontal = 12.dp))
                activeContext?.let { context ->
                    WorkspaceContextCard(context)
                    ProjectHomePanel(
                        context = context,
                        onOpenChat = onOpenChat,
                        onNavigate = onNavigate
                    )
                }
                if (artifacts.isEmpty()) {
                    ArtifactEmptyState(onCreateFromChat = onOpenChat)
                } else {
                    LazyColumn(
                        modifier              = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                        verticalArrangement   = Arrangement.spacedBy(10.dp),
                        contentPadding        = PaddingValues(vertical = 12.dp)
                    ) {
                        items(artifacts, key = { it.id }) { artifact ->
                            ArtifactCard(
                                artifact   = artifact,
                                isSelected = selectedArtifactId == artifact.id,
                                onClick    = { selectedArtifactId = if (selectedArtifactId == artifact.id) null else artifact.id },
                                onDelete   = { askConfirm(R.string.confirm_delete_artifact_title, R.string.confirm_delete_artifact_body) { artifactManager.deleteArtifact(artifact.id) } },
                                onPreview = { selected ->
                                    onNavigate(AiriRoute.artifactPreview(selected.id))
                                }
                            )
                        }
                    }
                }
            }
        }
        if (showNewWorkspace) {
            AlertDialog(
                onDismissRequest = { showNewWorkspace = false },
                title = { Text(stringResource(R.string.workspace_new_dialog_title), color = AiriTheme.onBackground) },
                text = {
                    OutlinedTextField(
                        value         = newWorkspaceName,
                        onValueChange = { newWorkspaceName = it },
                        label         = { Text(stringResource(R.string.workspace_name_label), fontSize = 13.sp) },
                        singleLine    = true,
                        modifier      = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor   = CosmicAccent.copy(0.6f),
                            unfocusedBorderColor = AiriTheme.outline,
                            focusedTextColor     = AiriTheme.onSurface,
                            unfocusedTextColor   = AiriTheme.onSurface
                        )
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (newWorkspaceName.isNotBlank()) {
                            workspaceRuntime.createSession(newWorkspaceName)
                            newWorkspaceName = ""
                            showNewWorkspace = false
                        }
                    }) { Text(stringResource(R.string.create), color = CosmicAccent) }
                },
                dismissButton = {
                    TextButton(onClick = { showNewWorkspace = false }) { Text(stringResource(R.string.cancel), color = AiriTheme.onBackground.copy(0.5f)) }
                },
                containerColor = AiriTheme.surface
            )
        }
    }
}

@Composable
private fun WorkspaceContextCard(context: com.airi.assistant.workspace.WorkspaceContext) {
    Surface(
        color = CosmicAccent.copy(alpha = 0.08f),
        shape = AIRIShapes.sm,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(context.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground)
            if (context.description.isNotBlank()) {
                Text(context.description, fontSize = 12.sp, color = AiriTheme.onBackground.copy(alpha = 0.62f), maxLines = 2)
            }
            Text(
                text = stringResource(
                    R.string.workspace_context_summary,
                    context.fileCount,
                    context.artifactCount,
                    context.taskCount,
                    context.activeTaskCount,
                    context.failedTaskCount
                ),
                fontSize = 11.sp,
                color = CosmicAccent
            )
            if (context.tags.isNotEmpty()) {
                Text(
                    text = context.tags.joinToString(" · "),
                    fontSize = 11.sp,
                    color = AiriTheme.onBackground.copy(alpha = 0.58f)
                )
            }
        }
    }
}

@Composable
private fun ProjectHomePanel(
    context: com.airi.assistant.workspace.WorkspaceContext,
    onOpenChat: () -> Unit,
    onNavigate: (String) -> Unit
) {
    val actionLabel = when (val action = context.nextAction) {
        is com.airi.assistant.workspace.WorkspaceNextAction.ReviewApprovals ->
            stringResource(R.string.project_home_review_approvals, action.pendingCount)
        is com.airi.assistant.workspace.WorkspaceNextAction.OpenActiveTask ->
            stringResource(R.string.project_home_open_active_task)
        is com.airi.assistant.workspace.WorkspaceNextAction.ReviewFailedTask ->
            stringResource(R.string.project_home_review_failed_task)
        com.airi.assistant.workspace.WorkspaceNextAction.AddProjectFile ->
            stringResource(R.string.project_home_add_file)
        com.airi.assistant.workspace.WorkspaceNextAction.StartProjectChat ->
            stringResource(R.string.project_home_start_chat)
    }
    val action = context.nextAction
    Surface(
        color = AiriTheme.surface,
        shape = AIRIShapes.sm,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.project_home_title),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = AiriTheme.onBackground
            )
            context.latestTask?.let { task ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = stringResource(R.string.project_home_latest_task),
                        fontSize = 11.sp,
                        color = AiriTheme.onSurfaceVariant
                    )
                    Text(task.title, fontSize = 13.sp, color = AiriTheme.onSurface)
                    task.currentStepTitle?.let { stepTitle ->
                        Text(
                            text = stringResource(R.string.project_home_current_step, stepTitle),
                            fontSize = 11.sp,
                            color = AiriTheme.onSurfaceVariant
                        )
                    }
                }
            } ?: Text(
                text = stringResource(R.string.project_home_no_task),
                fontSize = 12.sp,
                color = AiriTheme.onSurfaceVariant
            )
            if (context.pendingApprovalCount > 0) {
                Text(
                    text = stringResource(R.string.project_home_pending_approvals, context.pendingApprovalCount),
                    fontSize = 12.sp,
                    color = CosmicAccent
                )
            }
            OutlinedButton(
                onClick = {
                    when (action) {
                        is com.airi.assistant.workspace.WorkspaceNextAction.ReviewApprovals,
                        is com.airi.assistant.workspace.WorkspaceNextAction.OpenActiveTask,
                        is com.airi.assistant.workspace.WorkspaceNextAction.ReviewFailedTask ->
                            onNavigate(AiriRoute.AGENT_TASKS)
                        com.airi.assistant.workspace.WorkspaceNextAction.AddProjectFile ->
                            onNavigate(AiriRoute.LIBRARY)
                        com.airi.assistant.workspace.WorkspaceNextAction.StartProjectChat -> onOpenChat()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = AIRIShapes.sm,
                border = androidx.compose.foundation.BorderStroke(1.dp, CosmicAccent.copy(alpha = 0.48f))
            ) {
                Text(actionLabel, color = CosmicAccent, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ArtifactCard(
    artifact:   ArtifactManager.Artifact,
    isSelected: Boolean,
    onClick:    () -> Unit,
    onDelete:   () -> Unit,
    // : navigate to ArtifactPreviewScreen when the user taps "Preview"
    onPreview:  (ArtifactManager.Artifact) -> Unit = {}
) {
    Surface(
        shape    = AIRIShapes.md,
        color    = if (isSelected) CosmicAccent.copy(0.08f) else AiriTheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(artifact.type.emoji, fontSize = 18.sp)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.workspace_artifact_version, artifact.type.name, artifact.version, artifact.sizeBytes / 1024),
                    fontSize = 11.sp,
                    color = AiriTheme.onBackground.copy(0.4f),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Delete, stringResource(R.string.delete), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
            UnifiedAttachmentItemCard(
                item = artifact.toAttachmentPresentationItem(),
                onOpen = { onPreview(artifact) },
            )
            if (!artifact.description.isBlank()) {
                Text(artifact.description, fontSize = 12.sp, color = AiriTheme.onBackground.copy(0.55f))
            }
            AnimatedVisibility(visible = isSelected) {
                if (!artifact.previewSnippet.isNullOrBlank()) {
                    Text(
                        artifact.previewSnippet,
                        fontSize   = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color      = AiriTheme.onBackground.copy(0.6f),
                        lineHeight = 16.sp,
                        maxLines   = 12,
                        modifier   = Modifier.fillMaxWidth().clip(AIRIShapes.xs)
                            .background(AiriTheme.surface).padding(10.dp)
                    )
                }
                
                TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.workspace_preview), fontSize = 11.sp, color = CosmicAccent)
                }
            }
        }
    }
}

@Composable
private fun WorkspaceEmptyState(onCreate: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(Icons.Outlined.WorkOutline, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(48.dp))
            Text(stringResource(R.string.workspace_no_workspaces), fontSize = 16.sp, color = AiriTheme.onBackground.copy(0.6f))
            Text(stringResource(R.string.workspace_no_workspaces_desc), fontSize = 13.sp, color = AiriTheme.onBackground.copy(0.35f))
            Button(onClick = onCreate, colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent.copy(0.85f)), shape = AIRIShapes.md) {
                Icon(Icons.Outlined.Add, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.workspace_new_button))
            }
        }
    }
}

@Composable
private fun ArtifactEmptyState(onCreateFromChat: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.FolderOpen, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
            Text(stringResource(R.string.workspace_no_artifacts), fontSize = 15.sp, color = AiriTheme.onBackground.copy(0.5f))
            Text(stringResource(R.string.workspace_no_artifacts_desc), fontSize = 13.sp, color = AiriTheme.onBackground.copy(0.3f))
            OutlinedButton(onClick = onCreateFromChat, shape = AIRIShapes.sm,
                border = androidx.compose.foundation.BorderStroke(1.dp, CosmicAccent.copy(0.4f))) {
                Text(stringResource(R.string.workspace_open_chat), color = CosmicAccent, fontSize = 13.sp)
            }
        }
    }
}
