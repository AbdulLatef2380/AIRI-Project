package com.airi.assistant.ui.screens

import com.airi.assistant.ui.theme.AiriTextMuted
import com.airi.assistant.ui.theme.AiriTextTertiary
import com.airi.assistant.ui.components.rememberConfirmAction
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import android.app.ActivityManager
import android.os.Build
import android.os.StatFs

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.workspace.ArtifactManager
import com.airi.assistant.agent.durable.DurableTask
import com.airi.assistant.workspace.ProjectFileEditRuntime
import com.airi.assistant.workspace.ProjectFileManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(onBack: () -> Unit) {
    val askConfirm = rememberConfirmAction()
    val context = LocalContext.current
    val workspaceRuntime = ServiceLocator.workspaceRuntime
    val artifactManager = ServiceLocator.artifactManager
    val projectFileManager = ServiceLocator.projectFileManager
    val projectFileEditRuntime = ServiceLocator.projectFileEditRuntime
    val durableTaskManager = ServiceLocator.durableTaskManager
    val scope = rememberCoroutineScope()

    val activeProject by workspaceRuntime.activeSession.collectAsStateWithLifecycle()
    val allArtifacts by artifactManager.allArtifacts.collectAsStateWithLifecycle()
    val allProjectFiles by projectFileManager.files.collectAsStateWithLifecycle()
    val allTasks by durableTaskManager.tasks.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var selectedFileId by remember { mutableStateOf<String?>(null) }
    var editFile by remember { mutableStateOf<ProjectFileManager.ProjectFile?>(null) }
    var editCandidate by remember { mutableStateOf("") }
    var editProposal by remember { mutableStateOf<ProjectFileEditRuntime.Proposal?>(null) }
    var editUnavailable by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val projectId = activeProject?.sessionId ?: return@rememberLauncherForActivityResult
        uri?.let { selectedUri ->
            scope.launch { projectFileManager.importFromUri(projectId, selectedUri) }
        }
    }

    val projectId = activeProject?.sessionId
    var selectedEditTaskId by remember(projectId) { mutableStateOf<String?>(null) }
    val normalizedQuery = query.trim()
    val projectFiles = remember(projectId, allProjectFiles, normalizedQuery) {
        projectId?.let(projectFileManager::forProject).orEmpty().filter { file ->
            normalizedQuery.isBlank() ||
                file.name.contains(normalizedQuery, ignoreCase = true) ||
                file.mimeType.contains(normalizedQuery, ignoreCase = true) ||
                file.tags.any { tag -> tag.contains(normalizedQuery, ignoreCase = true) }
        }
    }
    val deletedProjectFiles = remember(projectId, allProjectFiles) {
        projectId?.let(projectFileManager::deletedForProject).orEmpty()
    }
    val projectArtifacts = remember(projectId, allArtifacts, normalizedQuery) {
        allArtifacts.filter { artifact ->
            artifact.sessionId == projectId && (
                normalizedQuery.isBlank() ||
                    artifact.name.contains(normalizedQuery, ignoreCase = true) ||
                    artifact.type.name.contains(normalizedQuery, ignoreCase = true) ||
                    artifact.description.contains(normalizedQuery, ignoreCase = true)
                )
        }
    }
    val editTaskSelection = remember(projectId, allTasks) {
        ProjectFileEditTaskSelector.select(allTasks, projectId)
    }
    val activeEditTask = editTaskSelection.task
        ?: editTaskSelection.eligibleTasks.firstOrNull { it.id == selectedEditTaskId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.library_title), fontWeight = FontWeight.Bold)
                        activeProject?.let { project ->
                            Text(
                                project.name,
                                fontSize = 12.sp,
                                color = AiriTheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(
                        enabled = activeProject != null,
                        onClick = { filePicker.launch(arrayOf("*/*")) }
                    ) {
                        Icon(
                            Icons.Outlined.Add,
                            contentDescription = stringResource(R.string.library_import_file),
                            tint = AiriTheme.onSurfaceVariant)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AiriTheme.background,
                    titleContentColor = AiriTheme.onBackground,
                    navigationIconContentColor = AiriTheme.onBackground
                )
            )
        },
        containerColor = AiriTheme.background
    ) { padding ->
        if (activeProject == null) {
            LibraryNoProjectState()
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DeviceStorageSummary(
                    context = context,
                    refreshKey = Triple(allProjectFiles, allArtifacts, allTasks)
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    placeholder = { Text(stringResource(R.string.library_search_files)) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CosmicAccent,
                        unfocusedBorderColor = AiriTheme.outline,
                        focusedTextColor = AiriTheme.onBackground,
                        unfocusedTextColor = AiriTheme.onBackground
                    )
                )
                if (projectFiles.isEmpty() && deletedProjectFiles.isEmpty() && projectArtifacts.isEmpty()) {
                    EmptyLibraryState(isFiltering = normalizedQuery.isNotBlank())
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (projectFiles.isNotEmpty()) {
                            item(key = "project-files-header") {
                                LibrarySectionHeader(
                                    stringResource(R.string.library_project_files),
                                    projectFiles.size
                                )
                            }
                            items(projectFiles, key = { "project-file-${it.id}" }) { file ->
                                ProjectFileRow(
                                    file = file,
                                    expanded = selectedFileId == file.id,
                                    onToggleExpanded = {
                                        selectedFileId = if (selectedFileId == file.id) null else file.id
                                    },
                                    onToggleFavorite = {
                                        projectFileManager.updateMetadata(
                                            id = file.id,
                                            isFavorite = !file.isFavorite
                                        )
                                    },
                                    onDelete = { projectFileManager.delete(file.id) },
                                    onIndex = {
                                        scope.launch {
                                            ServiceLocator.projectKnowledgeManager.indexProjectFile(file.id)
                                        }
                                    },
                                    onEdit = {
                                        scope.launch {
                                            val source = projectId?.let { activeId ->
                                                projectFileManager.readTextForEdit(activeId, file.id)
                                            }
                                            editFile = file
                                            selectedEditTaskId = null
                                            editProposal = null
                                            if (source == null) {
                                                editCandidate = ""
                                                editUnavailable = true
                                            } else {
                                                editCandidate = source
                                                editUnavailable = false
                                            }
                                        }
                                    }
                                )
                            }
                        }
                        if (deletedProjectFiles.isNotEmpty()) {
                            item(key = "deleted-project-files-header") {
                                LibrarySectionHeader(
                                    stringResource(R.string.library_deleted_files),
                                    deletedProjectFiles.size
                                )
                            }
                            items(deletedProjectFiles, key = { "deleted-project-file-${it.id}" }) { file ->
                                DeletedProjectFileRow(
                                    file = file,
                                    onRestore = {
                                        scope.launch { projectFileManager.restore(file.id) }
                                    },
                                    onPurge = { askConfirm(R.string.confirm_purge_file_title, R.string.confirm_purge_file_body) { projectFileManager.purge(file.id) } }
                                )
                            }
                        }
                        if (projectArtifacts.isNotEmpty()) {
                            item(key = "artifacts-header") {
                                LibrarySectionHeader(
                                    stringResource(R.string.library_generated_artifacts),
                                    projectArtifacts.size
                                )
                            }
                            items(projectArtifacts, key = { "artifact-${it.id}" }) { artifact ->
                                LibraryArtifactRow(artifact)
                            }
                        }
                    }
                }
            }
        }
    }

    editFile?.let { file ->
        ProjectFileEditDialog(
            file = file,
            activeTask = activeEditTask,
            requiresExplicitTaskChoice = editTaskSelection.requiresExplicitTaskChoice,
            eligibleTasks = editTaskSelection.eligibleTasks,
            candidate = editCandidate,
            proposal = editProposal,
            unavailable = editUnavailable,
            onCandidateChange = { editCandidate = it },
            onSelectTask = { selectedEditTaskId = it },
            onCreateProposal = {
                val task = activeEditTask ?: return@ProjectFileEditDialog
                val activeId = projectId ?: return@ProjectFileEditDialog
                scope.launch {
                    when (val result = projectFileEditRuntime.createProposal(
                        projectId = activeId,
                        taskId = task.id,
                        missionId = task.missionId ?: task.id,
                        runId = task.currentRunId ?: return@launch,
                        stepId = task.currentStepId ?: return@launch,
                        targetFileId = file.id,
                        candidateText = editCandidate
                    )) {
                        is ProjectFileEditRuntime.ProposalResult.Created -> {
                            editProposal = result.proposal
                            editUnavailable = false
                        }
                        else -> editUnavailable = true
                    }
                }
            },
            onRequestApproval = {
                val proposal = editProposal ?: return@ProjectFileEditDialog
                when (val result = projectFileEditRuntime.requestApproval(proposal.id)) {
                    is ProjectFileEditRuntime.ProposalResult.ApprovalPending -> {
                        editProposal = result.proposal
                        editUnavailable = false
                    }
                    else -> editUnavailable = true
                }
            },
            onDismiss = {
                editProposal?.takeIf { it.status == ProjectFileEditRuntime.ProposalStatus.DRAFT }
                    ?.let { projectFileEditRuntime.cancelProposal(it.id) }
                editFile = null
                editProposal = null
                editCandidate = ""
                selectedEditTaskId = null
                editUnavailable = false
            }
        )
    }
}

@Composable
private fun LibrarySectionHeader(title: String, count: Int) {
    Text(
        text = "$title · $count",
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = CosmicAccent,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
    )
}

@Composable
private fun ProjectFileRow(
    file: ProjectFileManager.ProjectFile,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDelete: () -> Unit,
    onIndex: () -> Unit,
    onEdit: () -> Unit
) {
    Surface(
        color = AiriTheme.surface,
        shape = AIRIShapes.sm,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpanded)
                .padding(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Description,
                    contentDescription = null,
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        file.name,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AiriTheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${file.mimeType} · ${file.sizeBytes / 1024} KB · ${file.lifecycle.name}",
                        fontSize = 12.sp,
                        color = AiriTheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onToggleFavorite, modifier = Modifier.size(36.dp)) {
                    Icon(
                        if (file.isFavorite) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                        contentDescription = stringResource(R.string.library_toggle_favorite),
                        tint = AiriTheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.delete),
                        tint = AiriTheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(
                            R.string.library_file_state,
                            file.extractionState.name,
                            file.indexState.name
                        ),
                        fontSize = 12.sp,
                        color = AiriTheme.onSurfaceVariant
                    )
                    if (file.previewText.isNotBlank()) {
                        Text(
                            file.previewText,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 8,
                            color = AiriTheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(AiriTheme.background, AIRIShapes.xs)
                                .padding(8.dp)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (
                            file.extractionState == ProjectFileManager.ExtractionState.EXTRACTED &&
                            file.indexState != ProjectFileManager.IndexState.INDEXED
                        ) {
                            TextButton(onClick = onIndex) {
                                Text(stringResource(R.string.library_index_file), color = CosmicAccent)
                            }
                        }
                        if (file.isReady && (file.mimeType.startsWith("text/") || file.mimeType in EDITABLE_APPLICATION_TYPES)) {
                            TextButton(onClick = onEdit) {
                                Text(stringResource(R.string.library_edit_file), color = CosmicAccent)
                            }
                        }
                    }
                    if (file.error.isNotBlank()) {
                        Text(
                            file.error,
                            fontSize = 12.sp,
                            color = AiriTheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectFileEditDialog(
    file: ProjectFileManager.ProjectFile,
    activeTask: DurableTask?,
    requiresExplicitTaskChoice: Boolean,
    eligibleTasks: List<DurableTask>,
    candidate: String,
    proposal: ProjectFileEditRuntime.Proposal?,
    unavailable: Boolean,
    onCandidateChange: (String) -> Unit,
    onSelectTask: (String) -> Unit,
    onCreateProposal: () -> Unit,
    onRequestApproval: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_edit_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    file.name,
                    fontSize = 12.sp,
                    color = AiriTheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (activeTask == null) {
                    Text(
                        stringResource(
                            if (requiresExplicitTaskChoice) {
                                R.string.library_edit_multiple_active_tasks
                            } else {
                                R.string.library_edit_no_active_task
                            }
                        ),
                        color = AiriTheme.error,
                        fontSize = 12.sp
                    )
                    if (requiresExplicitTaskChoice) {
                        eligibleTasks.forEach { task ->
                            TextButton(onClick = { onSelectTask(task.id) }) {
                                Text(
                                    task.title,
                                    color = CosmicAccent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else if (proposal == null) {
                    OutlinedTextField(
                        value = candidate,
                        onValueChange = onCandidateChange,
                        label = { Text(stringResource(R.string.library_edit_candidate_label)) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 7,
                        maxLines = 12,
                        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CosmicAccent,
                            unfocusedBorderColor = AiriTheme.outline,
                            focusedTextColor = AiriTheme.onBackground,
                            unfocusedTextColor = AiriTheme.onBackground
                        )
                    )
                } else {
                    Text(
                        stringResource(
                            R.string.library_edit_diff_summary,
                            proposal.diff.addedLineCount,
                            proposal.diff.removedLineCount
                        ),
                        fontSize = 12.sp,
                        color = CosmicAccent
                    )
                    if (proposal.diff.preview.isNotBlank()) {
                        Text(
                            proposal.diff.preview,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            maxLines = 12,
                            color = AiriTheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(AiriTheme.background, AIRIShapes.xs)
                                .padding(8.dp)
                        )
                    }
                    if (proposal.status == ProjectFileEditRuntime.ProposalStatus.PENDING_APPROVAL) {
                        Text(
                            stringResource(R.string.library_edit_waiting_approval),
                            fontSize = 12.sp,
                            color = CosmicAccent
                        )
                    }
                }
                if (unavailable) {
                    Text(
                        stringResource(R.string.library_edit_unavailable),
                        color = AiriTheme.error,
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            when {
                activeTask == null || proposal?.status == ProjectFileEditRuntime.ProposalStatus.PENDING_APPROVAL -> Unit
                proposal == null -> TextButton(onClick = onCreateProposal) {
                    Text(stringResource(R.string.library_edit_create_proposal), color = CosmicAccent)
                }
                else -> TextButton(onClick = onRequestApproval) {
                    Text(stringResource(R.string.library_edit_request_approval), color = CosmicAccent)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
private fun DeletedProjectFileRow(
    file: ProjectFileManager.ProjectFile,
    onRestore: () -> Unit,
    onPurge: () -> Unit
) {
    Surface(color = AiriTheme.surface, shape = AIRIShapes.sm, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.Description,
                contentDescription = null,
                tint = AiriTheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    file.name,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AiriTheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    file.mimeType,
                    fontSize = 12.sp,
                    color = AiriTheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onRestore) {
                Text(stringResource(R.string.library_restore_file), color = CosmicAccent)
            }
            IconButton(onClick = onPurge, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.library_purge_file),
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

private val EDITABLE_APPLICATION_TYPES = setOf(
    "application/json",
    "application/xml",
    "application/javascript",
    "application/sql",
    "application/x-yaml"
)

@Composable
private fun LibraryArtifactRow(artifact: ArtifactManager.Artifact) {
    Surface(color = AiriTheme.surface, shape = AIRIShapes.sm, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Description, contentDescription = null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(artifact.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground)
                Text(stringResource(R.string.artifact_size_version, artifact.type.name, artifact.sizeBytes / 1024, artifact.version), fontSize = 12.sp, color = AiriTheme.onSurfaceVariant)
                if (artifact.description.isNotBlank()) {
                    Text(artifact.description, fontSize = 12.sp, color = AiriTheme.onSurfaceVariant, maxLines = 2)
                }
                if (artifact.taskId != null && artifact.runId != null && artifact.stepId != null) {
                    Spacer(Modifier.size(4.dp))
                    Text(
                        stringResource(R.string.library_artifact_execution_evidence),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CosmicAccent
                    )
                    Text(
                        stringResource(
                            R.string.library_artifact_execution,
                            artifact.taskId,
                            artifact.runId,
                            artifact.stepId
                        ),
                        fontSize = 12.sp,
                        color = AiriTheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val toolOrModel = listOfNotNull(artifact.toolId, artifact.modelId)
                    if (toolOrModel.isNotEmpty()) {
                        Text(
                            stringResource(
                                R.string.library_artifact_tool_model,
                                artifact.toolId ?: "—",
                                artifact.modelId ?: "—"
                            ),
                            fontSize = 12.sp,
                            color = AiriTheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (artifact.provenanceSummary.isNotBlank()) {
                        Text(
                            artifact.provenanceSummary,
                            fontSize = 12.sp,
                            color = AiriTheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (artifact.contentHash.isNotBlank()) {
                        Text(
                            stringResource(
                                R.string.library_artifact_integrity,
                                artifact.contentHash.take(12)
                            ),
                            fontSize = 12.sp,
                            color = AiriTextMuted
                        )
                    }
                }
            }
        }
    }
}

private data class DeviceStorageUsage(
    val appBytes: Long,
    val availableBytes: Long,
    val totalBytes: Long,
    val availableRamBytes: Long,
    val totalRamBytes: Long,
    val deviceName: String
)

@Composable
private fun DeviceStorageSummary(context: android.content.Context, refreshKey: Any) {
    var usage by remember(context) { mutableStateOf<DeviceStorageUsage?>(null) }
    LaunchedEffect(context, refreshKey) {
        while (true) {
        usage = withContext(Dispatchers.IO) {
            val roots = listOfNotNull(
                context.filesDir,
                context.noBackupFilesDir,
                context.cacheDir,
                context.externalCacheDir,
                context.getExternalFilesDir(null)
            ).distinctBy { it.absolutePath }
            val stat = StatFs(context.filesDir.absolutePath)
            val memory = context.getSystemService(ActivityManager::class.java)
            val info = ActivityManager.MemoryInfo()
            memory?.getMemoryInfo(info)
            DeviceStorageUsage(
                appBytes = roots.sumOf { root ->
                    root.walkTopDown().filter { it.isFile }.sumOf { file -> file.length().coerceAtLeast(0L) }
                },
                availableBytes = stat.availableBytes.coerceAtLeast(0L),
                totalBytes = stat.totalBytes.coerceAtLeast(0L),
                availableRamBytes = info?.availMem?.coerceAtLeast(0L) ?: 0L,
                totalRamBytes = info?.totalMem?.coerceAtLeast(0L) ?: 0L,
                deviceName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}".trim()
            )
        }
            kotlinx.coroutines.delay(5_000L)
        }
    }
    val current = usage
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = AIRIShapes.md,
        color = AiriTheme.surfaceVariant.copy(alpha = 0.55f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.library_device_storage), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(current?.deviceName ?: "—", color = AiriTheme.onBackground, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(
                        R.string.library_airi_data,
                        current?.appBytes?.let(::formatStorageBytes) ?: "—"
                    ),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(stringResource(R.string.library_free_total, current?.availableBytes?.let(::formatStorageBytes) ?: "—", current?.totalBytes?.let(::formatStorageBytes) ?: "—"), color = CosmicAccent, fontSize = 12.sp)
                Text(stringResource(R.string.library_ram_total_available, current?.totalRamBytes?.let(::formatStorageBytes) ?: "—", current?.availableRamBytes?.let(::formatStorageBytes) ?: "—"), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            }
        }
    }
}

private fun formatStorageBytes(bytes: Long): String = when {
    bytes < 1024L * 1024L -> "%.1f KB".format(bytes / 1024f)
    bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024f * 1024f))
    else -> "%.1f GB".format(bytes / (1024f * 1024f * 1024f))
}

@Composable
private fun LibraryNoProjectState() {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            Icons.Outlined.CollectionsBookmark,
            contentDescription = null,
            modifier = Modifier.size(56.dp),
            tint = AiriTextTertiary
        )
        Spacer(Modifier.size(14.dp))
        Text(stringResource(R.string.library_select_project_title), fontSize = 18.sp, fontWeight = FontWeight.Medium, color = AiriTheme.onBackground)
        Text(stringResource(R.string.library_select_project_description), fontSize = 14.sp, color = AiriTheme.onSurfaceVariant)
    }
}

@Composable
private fun EmptyLibraryState(isFiltering: Boolean) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null, modifier = Modifier.size(56.dp), tint = AiriTextTertiary)
        Spacer(Modifier.size(14.dp))
        Text(
            stringResource(if (isFiltering) R.string.library_no_matching_files else R.string.library_no_files),
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium,
            color = AiriTheme.onBackground
        )
        Text(
            stringResource(if (isFiltering) R.string.library_no_matching_files_description else R.string.library_no_files_description),
            fontSize = 14.sp,
            color = AiriTheme.onSurfaceVariant
        )
    }
}
