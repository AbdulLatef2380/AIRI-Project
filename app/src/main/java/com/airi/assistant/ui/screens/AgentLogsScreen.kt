package com.airi.assistant.ui.screens

import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import com.airi.assistant.ui.theme.*

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import com.airi.assistant.R
import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.viewmodel.AgentViewModel
import com.airi.assistant.ui.trace.traceCardSurface
import com.airi.assistant.ui.trace.traceFailureColor
import com.airi.assistant.ui.trace.traceSuccessColor
import com.airi.assistant.ui.trace.traceWarningColor
import android.text.format.DateUtils
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun AgentLogsScreen(
    viewModel: AgentViewModel,
    onBack: () -> Unit,
    onTraceSelected: () -> Unit
) {
    val traces by viewModel.traces.collectAsState()
    val failureColor = traceFailureColor()
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<AgentTrace?>(null) }
    var filter by rememberSaveable { mutableStateOf(RunFilter.ALL) }
    val groups = remember(traces, query, filter) { buildRunList(traces, query, filter) }
    val isEmpty = groups.isEmpty()

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AiriTheme.background.copy(alpha = 0.65f)
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back), tint = AiriTheme.onBackground)
                    }
                },
                title = {
                    Column {
                        Text(stringResource(R.string.agent_logs), fontWeight = FontWeight.Bold, color = AiriTheme.onBackground, fontSize = 16.sp)
                        Text(stringResource(R.string.traces_recorded, traces.size), fontSize = 11.sp, color = AiriTheme.onSurfaceVariant)
                    }
                },
                actions = {
                    if (traces.isNotEmpty()) {
                        IconButton(onClick = {
                            searchOpen = !searchOpen
                            if (!searchOpen) query = ""
                        }) {
                            Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.agent_logs_search_cd), tint = AiriTheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { confirmClear = true }) {
                            Text(stringResource(R.string.clear), color = failureColor.copy(alpha = 0.9f), fontSize = 12.sp)
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        if (searchOpen && traces.isNotEmpty()) {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    viewModel.searchArchivedRuns(it)
                },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.agent_logs_search_hint), fontSize = 13.sp) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)
            )
        }
        if (traces.isNotEmpty()) {
            RunSummaryStrip(traces)
            RunFilterChips(traces = traces, selected = filter, onSelect = { filter = it })
        }
        if (isEmpty) {
            Box(
                modifier = Modifier
                    .fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Outlined.ManageHistory,
                        contentDescription = null,
                        tint = AiriTheme.onSurfaceVariant,
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(if (traces.isEmpty()) R.string.agent_logs_no_traces else R.string.agent_logs_no_matches),
                        color = AiriTheme.onSurfaceVariant, fontSize = 16.sp, fontWeight = FontWeight.Medium
                    )
                    if (traces.isEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.agent_logs_empty_hint),
                            color = AiriTheme.outline,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                groups.forEach { group ->
                    stickyHeader(key = "day-${group.dayStartMs}-${group.bucket}") {
                        RunDayHeader(group)
                    }
                    items(group.runs, key = { it.id }) { trace ->
                        SwipeableRunCard(
                            trace = trace,
                            onClick = {
                                viewModel.selectTrace(trace)
                                onTraceSelected()
                            },
                            onDelete = { pendingDelete = trace }
                        )
                    }
                }
            }
        }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.agent_logs_clear_title)) },
            text = { Text(stringResource(R.string.agent_logs_clear_message, traces.size)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    query = ""
                    searchOpen = false
                    viewModel.clearLogs()
                }) { Text(stringResource(R.string.clear), color = failureColor) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.agent_logs_delete_title)) },
            text = { Text(stringResource(R.string.agent_logs_delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    viewModel.deleteTrace(target)
                }) { Text(stringResource(R.string.delete), color = failureColor) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun RunSummaryStrip(traces: List<AgentTrace>) {
    val counts = remember(traces) {
        val statuses = traces.map { it.runStatus() }
        Triple(
            statuses.count { it == RunStatus.COMPLETED },
            statuses.count { it == RunStatus.FAILED },
            statuses.count { it == RunStatus.RUNNING },
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SummaryTile(counts.first, stringResource(R.string.run_status_completed), traceSuccessColor(), Modifier.weight(1f))
        SummaryTile(counts.second, stringResource(R.string.run_status_failed), traceFailureColor(), Modifier.weight(1f))
        SummaryTile(counts.third, stringResource(R.string.run_status_running), CosmicAccent, Modifier.weight(1f))
    }
}

@Composable
private fun SummaryTile(count: Int, label: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(AIRIShapes.md)
            .background(traceCardSurface())
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = "$label: $count" },
    ) {
        Text("$count", color = if (count > 0) color else AiriTheme.outline, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(label, color = AiriTheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RunFilterChips(traces: List<AgentTrace>, selected: RunFilter, onSelect: (RunFilter) -> Unit) {
    val counts = remember(traces) { RunFilter.values().associateWith { traces.countFor(it) } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RunFilter.values().forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = {
                    val name = stringResource(
                        when (option) {
                            RunFilter.ALL -> R.string.run_filter_all
                            RunFilter.RUNNING -> R.string.run_filter_running
                            RunFilter.FAILED -> R.string.run_filter_failed
                            RunFilter.HAS_FILES -> R.string.run_filter_files
                            RunFilter.PLANNING -> R.string.run_filter_planning
                            RunFilter.MODEL -> R.string.run_filter_model
                            RunFilter.TOOLS -> R.string.run_filter_tools
                            RunFilter.APPROVALS -> R.string.run_filter_approvals
                            RunFilter.GENUI -> R.string.run_filter_genui
                            RunFilter.ARTIFACTS -> R.string.run_filter_artifacts
                            RunFilter.ERRORS -> R.string.run_filter_errors
                            RunFilter.RECOVERY -> R.string.run_filter_recovery
                            RunFilter.EXTERNAL_OPERATIONS -> R.string.run_filter_external_operations
                            RunFilter.SUBAGENTS -> R.string.run_filter_subagents
                        }
                    )
                    val count = counts[option] ?: 0
                    Text(
                        text = if (count > 0) "$name · $count" else name,
                        fontSize = 12.sp,
                    )
                },
            )
        }
    }
}

@Composable
private fun RunDayHeader(group: RunDayGroup) {
    val label = when (group.bucket) {
        RunDayBucket.TODAY -> stringResource(R.string.run_day_today)
        RunDayBucket.YESTERDAY -> stringResource(R.string.run_day_yesterday)
        RunDayBucket.OTHER -> remember(group.dayStartMs) {
            DateUtils.formatDateTime(
                null, group.dayStartMs,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_MONTH,
            ).toString()
        }
    }
    Text(
        text = "$label · ${group.runs.size}",
        color = AiriTheme.onSurfaceVariant,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .fillMaxWidth()
            .background(AiriTheme.background.copy(alpha = 0.9f))
            .padding(vertical = 6.dp)
            .semantics { contentDescription = "$label, ${group.runs.size}" },
    )
}

/**
 * Swipe either way to request deletion. The dismiss never commits on its own: it opens the
 * confirmation dialog and the card snaps back, so a stray swipe cannot lose a run.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableRunCard(trace: AgentTrace, onClick: () -> Unit, onDelete: () -> Unit) {
    val failureColor = traceFailureColor()
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value != SwipeToDismissBoxValue.Settled) onDelete()
            false
        }
    )
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(AIRIShapes.md)
                    .background(failureColor.copy(alpha = 0.18f))
                    .padding(horizontal = 20.dp),
                contentAlignment = if (state.dismissDirection == SwipeToDismissBoxValue.StartToEnd)
                    Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.agent_logs_delete_cd),
                    tint = failureColor,
                )
            }
        },
    ) {
        RunCard(trace = trace, onClick = onClick, onDelete = onDelete)
    }
}

@Composable
private fun StatusBadge(status: RunStatus) {
    val failureColor = traceFailureColor()
    val successColor = traceSuccessColor()
    val (label, color) = when (status) {
        RunStatus.RUNNING -> stringResource(R.string.run_status_running) to CosmicAccent
        RunStatus.WAITING -> stringResource(R.string.run_status_waiting) to traceWarningColor()
        RunStatus.COMPLETED -> stringResource(R.string.run_status_completed) to successColor
        RunStatus.INTERRUPTED -> stringResource(R.string.run_status_interrupted) to AiriTheme.onSurfaceVariant
        RunStatus.FAILED -> stringResource(R.string.run_status_failed) to failureColor
    }
    Text(
        text = label,
        color = color,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun RunCard(
    trace: AgentTrace,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val failureColor = traceFailureColor()
    val warningColor = traceWarningColor()
    val timeStr = remember(trace.timestamp) { formatTraceDate(trace.timestamp) }
    val status = remember(trace) { trace.runStatus() }
    val counters = remember(trace.steps) { trace.runCounters() }
    val preview = remember(trace.finalResult) { trace.resultPreview() }
    val durationMs = remember(trace.steps) { trace.runDurationMs() }
    val tokens = remember(trace.steps) { trace.tokenTotals() }
    val failedStep = remember(trace.steps, status) { if (status == RunStatus.FAILED) trace.firstFailedStep() else null }
    val insights = remember(trace) { trace.runInsights() }
    val modelLine = listOfNotNull(
        (trace.resolvedModel ?: trace.model)?.takeIf { it.isNotBlank() },
        (trace.resolvedProvider ?: trace.provider)?.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AIRIShapes.md)
            .background(traceCardSurface())
            .border(
                1.dp,
                when (status) {
                    RunStatus.RUNNING -> CosmicAccent.copy(alpha = 0.35f)
                    RunStatus.WAITING -> warningColor.copy(alpha = 0.3f)
                    RunStatus.FAILED -> failureColor.copy(alpha = 0.25f)
                    RunStatus.INTERRUPTED -> AiriTheme.outline.copy(alpha = 0.7f)
                    RunStatus.COMPLETED -> AiriTheme.outline
                },
                AIRIShapes.md
            )
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                        when (status) {
                            RunStatus.FAILED -> failureColor.copy(alpha = 0.15f)
                            RunStatus.WAITING -> warningColor.copy(alpha = 0.15f)
                            RunStatus.INTERRUPTED -> AiriTheme.outline.copy(alpha = 0.15f)
                            else -> CosmicAccent.copy(alpha = 0.15f)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (status == RunStatus.RUNNING) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = CosmicAccent
                    )
                } else {
                    Icon(
                        when (status) {
                            RunStatus.COMPLETED -> Icons.Outlined.CheckCircle
                            RunStatus.INTERRUPTED -> Icons.Outlined.PauseCircle
                            else -> Icons.Outlined.Error
                        },
                        contentDescription = null,
                        tint = AiriTheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = trace.runTitle(),
                    color = AiriTheme.onBackground.copy(alpha = 0.9f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusBadge(status)
                    Text(text = timeStr, color = AiriTheme.outline, fontSize = 11.sp)
                    if (durationMs > 0L) {
                        Text("•", color = AiriTheme.outline.copy(alpha = 0.6f), fontSize = 10.sp)
                        Text(
                            text = DateUtils.formatElapsedTime((durationMs / 1000L).coerceAtLeast(1L)),
                            color = AiriTheme.outline,
                            fontSize = 11.sp
                        )
                    }
                }
                if (modelLine.isNotEmpty()) {
                    Text(
                        text = modelLine,
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = when (insights.executionSource) {
                            "local" -> stringResource(R.string.run_execution_local)
                            "cloud" -> stringResource(R.string.run_execution_cloud)
                            "hybrid" -> stringResource(R.string.run_execution_hybrid)
                            "fallback" -> stringResource(R.string.run_execution_fallback)
                            "provider_unavailable" -> stringResource(R.string.run_execution_provider_unavailable)
                            "waiting_network" -> stringResource(R.string.run_execution_waiting_network)
                            else -> stringResource(R.string.run_execution_unknown)
                        }, color = if (insights.fallbackOccurred || insights.providerUnavailable || insights.waitingForNetwork) traceWarningColor() else AiriTheme.onSurfaceVariant, fontSize = 10.sp,
                    )
                    if (trace.messageId != null) Text(stringResource(R.string.run_message_linked), color = AiriTheme.onSurfaceVariant, fontSize = 10.sp)
                    if (insights.subagentCount > 0) Text(stringResource(R.string.run_subagents, insights.subagentCount), color = CosmicAccent, fontSize = 10.sp)
                    if (insights.hasArtifacts || insights.hasGenUi) Text(stringResource(R.string.run_artifacts_genui), color = CosmicAccent, fontSize = 10.sp)
                }
                insights.latestEvent?.let {
                    Text(stringResource(R.string.run_latest_event, it), color = AiriTheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (insights.pendingApprovals > 0 || insights.pendingExternalOperations > 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (insights.pendingApprovals > 0) Text(stringResource(R.string.run_pending_approvals, insights.pendingApprovals), color = warningColor, fontSize = 10.sp)
                        if (insights.pendingExternalOperations > 0) Text(stringResource(R.string.run_pending_external, insights.pendingExternalOperations), color = warningColor, fontSize = 10.sp)
                    }
                }
                if (insights.requiresReconciliation) {
                    Text(stringResource(R.string.run_reconciliation_required), color = warningColor, fontSize = 10.sp, maxLines = 2)
                }
                if (counters.total > 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (counters.files > 0) CounterText(pluralStringResource(R.plurals.run_counter_files, counters.files, counters.files))
                        if (counters.commands > 0) CounterText(pluralStringResource(R.plurals.run_counter_commands, counters.commands, counters.commands))
                        if (counters.tools > 0) CounterText(pluralStringResource(R.plurals.run_counter_tools, counters.tools, counters.tools))
                    }
                }
                tokens?.let {
                    CounterText(stringResource(R.string.run_tokens_total, formatTokenCount(it.total)))
                }
                failedStep?.let {
                    Text(
                        text = stringResource(R.string.trace_failed_at, it.displayName),
                        color = failureColor.copy(alpha = 0.9f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (preview.isNotEmpty()) {
                    Text(
                        text = preview,
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (trace.truncated || trace.hasErrors) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (trace.truncated) {
                            Text(
                                text = stringResource(R.string.agent_logs_hidden_steps, trace.droppedSteps),
                                color = warningColor.copy(alpha = 0.85f),
                                fontSize = 11.sp
                            )
                        }
                        if (trace.hasErrors) {
                            Text(
                                text = stringResource(R.string.agent_logs_has_errors),
                                color = failureColor.copy(alpha = 0.8f),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.agent_logs_delete_cd),
                    tint = AiriTheme.outline,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun CounterText(text: String) {
    Text(text = text, color = CosmicAccent.copy(alpha = 0.8f), fontSize = 11.sp)
}
