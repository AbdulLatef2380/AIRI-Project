package com.airi.assistant.ui.screens

import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import com.airi.assistant.ui.theme.*

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.ai.agent.trace.AgentStep
import com.airi.assistant.ai.agent.trace.AgentStepType
import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.ai.agent.trace.AgentTraceManager
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.viewmodel.AgentViewModel
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R
import com.airi.assistant.core.ExecutionStatusBus
import com.airi.assistant.core.ExecutionTraceArchive
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.ui.activity.AgentActivityBus
import android.content.Intent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import com.airi.assistant.agent.loop.tool.AgentFileCards
import com.airi.assistant.agent.loop.tool.AgentFileWriter
import com.airi.assistant.ui.components.AgentFileCards as AgentFileCardsRow
import com.airi.assistant.ui.trace.InlineExecutionTrace
import com.airi.assistant.ui.trace.executionTraceAdmitted
import com.airi.assistant.ui.trace.traceCardSurface
import com.airi.assistant.ui.trace.traceFailureColor
import com.airi.assistant.ui.trace.traceSuccessColor
import com.airi.assistant.ui.trace.traceWarningColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.paging.compose.collectAsLazyPagingItems
import com.airi.assistant.data.run.AgentRunEntity
import com.airi.assistant.data.run.AgentRunRebuilder
import com.airi.assistant.data.run.AgentRunStore

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentTraceDetailScreen(
    viewModel: AgentViewModel,
    onBack: () -> Unit,
    onOpenMessage: (sessionId: String, messageId: Long) -> Unit = { _, _ -> },
) {
    val trace by viewModel.selectedTrace.collectAsState()

    if (trace == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val t = trace ?: return  // trace was null-checked above; ?: return handles race
    val failureColor = traceFailureColor()
    val successColor = traceSuccessColor()
    val warningColor = traceWarningColor()
    val tokenTotals = remember(t.steps) { t.tokenTotals() }
    val costTotals = remember(t.steps) { t.costTotals() }
    val totalMs = remember(t.steps) { t.runDurationMs() }
    val failedStep = remember(t.steps, t.success, t.inProgress) { if (!t.success && !t.inProgress) t.firstFailedStep() else null }
    val insights = remember(t) { t.runInsights() }
    val timeStr = remember(t.timestamp) { formatTraceDate(t.timestamp, withSeconds = true) }
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.agent_logs_copied)
    var confirmDelete by remember { mutableStateOf(false) }
    var stepDetail by remember { mutableStateOf<AgentStep?>(null) }
    val shareTitle = stringResource(R.string.agent_logs_share_chooser)
    val canOpenMessage = !t.inProgress && t.sessionId.isNotBlank() && (t.messageId ?: 0L) > 0L

    // One timeline for logs and chat: the same events the inline chat panel renders. While the run
    // is live they come from the bus; afterwards from the bus history or the per-message archive.
    val liveEvents by ExecutionStatusBus.trace.collectAsState()
    val activityEvents by AgentActivityBus.recentEvents.collectAsState()
    val pagedHistoricalEvents = remember(t.id) { AgentRunStore.pagingEvents(t.id) }
        .collectAsLazyPagingItems()
    val headerRun = remember(t.id, t.timestamp, t.executionId) {
        AgentRunEntity(
            id = t.id,
            title = t.originalInput,
            status = if (t.success) "COMPLETED" else "FAILED",
            startedAtMs = t.timestamp,
            model = t.model,
            provider = t.provider,
            request = t.originalInput,
            answer = t.finalResult,
            executionId = t.executionId,
            sessionId = t.sessionId,
            messageId = t.messageId,
        )
    }
    val pagedEventsSnapshot = remember(pagedHistoricalEvents.itemCount) {
        (0 until pagedHistoricalEvents.itemCount).mapNotNull { pagedHistoricalEvents.peek(it) }
    }
    val pagedTraceEvents = remember(pagedEventsSnapshot) {
        pagedEventsSnapshot.map { AgentRunRebuilder.toExecutionEvent(headerRun, it) }
    }
    val storedEvents by produceState<List<ExecutionTraceEvent>?>(null, t.executionId, t.messageId) {
        value = withContext(Dispatchers.IO) {
            ExecutionStatusBus.traceSnapshot(t.executionId).ifEmpty {
                t.messageId?.let { id -> ExecutionTraceArchive.getAll(listOf(id))[id] }.orEmpty()
            }
        }
    }
    val usingLive = t.executionId.isNotBlank() && liveEvents.firstOrNull()?.executionId == t.executionId
    val events = if (usingLive) liveEvents else storedEvents.orEmpty().ifEmpty { pagedTraceEvents }
    // Until the stored events are read, do not flash the raw step list and then swap it for the timeline.
    val eventsLoading = !usingLive && storedEvents == null &&
        pagedHistoricalEvents.itemCount == 0 && t.executionId.isNotBlank()
    val hasUnified = remember(t.executionId, events, activityEvents) {
        executionTraceAdmitted(t.executionId, events, activityEvents)
    }
    var rawToggle by remember(t.id) { mutableStateOf<Boolean?>(null) }
    val showRawSteps = rawToggle ?: (!hasUnified && !eventsLoading)
    val hasHistoricalSteps = pagedHistoricalEvents.itemCount > 0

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
                        Text(stringResource(R.string.trace_detail_title), fontWeight = FontWeight.Bold, color = AiriTheme.onBackground, fontSize = 16.sp)
                        Text(timeStr, fontSize = 11.sp, color = AiriTheme.onSurfaceVariant)
                    }
                },
                actions = {
                    IconButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, t.toClipboardText().take(TRACE_SHARE_MAX_CHARS))
                        }
                        runCatching { context.startActivity(Intent.createChooser(send, shareTitle)) }
                    }) {
                        Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.agent_logs_share_cd), tint = AiriTheme.onSurfaceVariant)
                    }
                    IconButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("trace", t.toClipboardText()))
                        Toast.makeText(context, copiedMessage, Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.agent_logs_copy_cd), tint = AiriTheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.agent_logs_delete_cd), tint = AiriTheme.onSurfaceVariant)
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                TraceDetailCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Forum, contentDescription = null,
                            tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.trace_user_input_label), color = CosmicAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(t.originalInput, color = AiriTheme.onBackground.copy(alpha = 0.9f), fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AIRIShapes.md)
                        .background(
                            if (t.success || t.inProgress) (if (t.inProgress) CosmicAccent else successColor).copy(alpha = 0.1f)
                            else failureColor.copy(alpha = 0.1f)
                        )
                        .border(
                            1.dp,
                            if (t.inProgress) CosmicAccent.copy(alpha = 0.25f)
                            else if (t.success) successColor.copy(alpha = 0.25f)
                            else failureColor.copy(alpha = 0.25f),
                            AIRIShapes.md
                        )
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (t.inProgress) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = CosmicAccent
                            )
                        } else {
                            Icon(
                                if (t.success) Icons.Outlined.CheckCircle else Icons.Outlined.Error,
                                contentDescription = null,
                                tint = if (t.success) successColor else failureColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                when {
                                    t.inProgress -> R.string.trace_in_progress
                                    t.success -> R.string.trace_execution_successful
                                    else -> R.string.trace_execution_failed
                                }
                            ),
                            color = if (t.inProgress) CosmicAccent else if (t.success) successColor else failureColor,
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = stringResource(R.string.trace_steps_ratio, t.successCount, t.stepCount) +
                            if (totalMs > 0L) " · " + android.text.format.DateUtils.formatElapsedTime((totalMs / 1000L).coerceAtLeast(1L)) else "",
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
            }
            item {
                TraceDetailCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TraceMetadataRow(stringResource(R.string.execution_mode), when (insights.mode) {
                            "local" -> stringResource(R.string.run_execution_local)
                            "cloud" -> stringResource(R.string.run_execution_cloud)
                            else -> stringResource(R.string.run_execution_unknown)
                        })
                        TraceMetadataRow(stringResource(R.string.run_execution_source), when (insights.executionSource) {
                            "local" -> stringResource(R.string.run_execution_local)
                            "cloud" -> stringResource(R.string.run_execution_cloud)
                            "hybrid" -> stringResource(R.string.run_execution_hybrid)
                            "fallback" -> stringResource(R.string.run_execution_fallback)
                            "provider_unavailable" -> stringResource(R.string.run_execution_provider_unavailable)
                            "waiting_network" -> stringResource(R.string.run_execution_waiting_network)
                            else -> stringResource(R.string.run_execution_unknown)
                        })
                        insights.latestEvent?.let { TraceMetadataRow(stringResource(R.string.run_label_latest_event), it) }
                        if (insights.pendingApprovals > 0) TraceMetadataRow(stringResource(R.string.task_approvals), stringResource(R.string.run_pending_approvals, insights.pendingApprovals))
                        if (insights.pendingExternalOperations > 0) TraceMetadataRow(stringResource(R.string.run_label_pending_external), insights.pendingExternalOperations.toString())
                        if (insights.subagentCount > 0) TraceMetadataRow(stringResource(R.string.run_label_subagents), insights.subagentCount.toString())
                        if (insights.hasArtifacts || insights.hasGenUi) TraceMetadataRow(stringResource(R.string.run_artifacts_genui), stringResource(R.string.run_artifacts_genui))
                        if (t.messageId != null) TraceMetadataRow(stringResource(R.string.run_message_linked), t.messageId.toString())
                        if (insights.requiresReconciliation) Text(stringResource(R.string.run_reconciliation_required), color = warningColor, fontSize = 12.sp)
                        insights.diagnosticSummary?.let { Text(stringResource(R.string.run_diagnostic_code, it), color = warningColor, fontSize = 12.sp) }
                    }
                }
            }
            failedStep?.let { step ->
                item {
                    Text(
                        text = stringResource(R.string.trace_failed_at, step.displayName),
                        color = failureColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (canOpenMessage) {
                item {
                    OutlinedButton(
                        onClick = { onOpenMessage(t.sessionId, t.messageId ?: 0L) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Forum, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.agent_logs_open_message), fontSize = 13.sp)
                    }
                }
            }
            if (hasUnified) {
                item {
                    InlineExecutionTrace(
                        executionId = t.executionId,
                        entries = events,
                        isWorking = t.inProgress,
                        activityEvents = activityEvents,
                    )
                }
            }
            if (t.truncated) {
                item {
                    Text(
                        text = pluralStringResource(R.plurals.trace_truncated_note, t.droppedSteps, t.droppedSteps),
                        color = warningColor.copy(alpha = 0.9f),
                        fontSize = 12.sp
                    )
                }
            }
            if (t.model?.isNotBlank() == true || t.provider?.isNotBlank() == true ||
                t.estimatedOutputTokens != null || t.firstVisibleTokenLatencyMs != null ||
                tokenTotals != null || costTotals != null || t.source == AgentTrace.SOURCE_CHAT
            ) {
                item {
                    TraceDetailCard {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (t.source == AgentTrace.SOURCE_CHAT && t.agentId.isNotBlank()) {
                                TraceMetadataRow(
                                    stringResource(R.string.trace_metadata_agent),
                                    if (t.agentVersion.isBlank() || t.agentVersion == AgentTrace.DEFAULT_AGENT_VERSION) t.agentId
                                    else "${t.agentId} · ${t.agentVersion}",
                                )
                            }
                            t.model?.takeIf { it.isNotBlank() }?.let {
                                TraceMetadataRow(stringResource(R.string.trace_metadata_model), it)
                            }
                            t.provider?.takeIf { it.isNotBlank() }?.let {
                                TraceMetadataRow(stringResource(R.string.trace_metadata_provider), it)
                            }
                            tokenTotals?.let {
                                TraceMetadataRow(
                                    stringResource(R.string.trace_metadata_tokens),
                                    stringResource(R.string.trace_tokens_value, formatTokenCount(it.prompt), formatTokenCount(it.output)),
                                )
                            }
                            costTotals?.let { cost ->
                                val amountText = cost.amounts.entries.joinToString(" + ") { (currency, amount) -> "$currency $amount" }
                                TraceMetadataRow(
                                    stringResource(R.string.trace_metadata_cost),
                                    when {
                                        !cost.hasAmount -> stringResource(R.string.trace_cost_unavailable)
                                        cost.partial -> stringResource(R.string.trace_cost_partial, amountText)
                                        cost.estimated -> stringResource(R.string.trace_cost_estimated, amountText)
                                        else -> amountText
                                    },
                                )
                            }
                            t.estimatedOutputTokens?.let {
                                Text(
                                    stringResource(R.string.trace_metadata_estimated_output_tokens, it),
                                    color = AiriTheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                )
                            }
                            t.firstVisibleTokenLatencyMs?.let {
                                Text(
                                    stringResource(R.string.trace_metadata_first_visible_token, it),
                                    color = AiriTheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }
            if (t.steps.isNotEmpty() || hasHistoricalSteps) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (hasUnified) Modifier.clickable { rawToggle = !showRawSteps } else Modifier)
                            .padding(vertical = 2.dp)
                    ) {
                        Icon(Icons.Outlined.Timeline, contentDescription = null,
                            tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.trace_execution_steps), color = CosmicAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        if (hasUnified) {
                            Spacer(Modifier.weight(1f))
                            Text(
                                stringResource(if (showRawSteps) R.string.trace_hide_raw_steps else R.string.trace_show_raw_steps),
                                color = AiriTheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
                if (showRawSteps) {
                    if (hasHistoricalSteps && t.steps.isEmpty()) {
                        items(
                            count = pagedHistoricalEvents.itemCount,
                            key = { index -> pagedHistoricalEvents.peek(index)?.eventId ?: "event-$index" },
                        ) { index ->
                            val event = pagedHistoricalEvents[index]
                            event?.let {
                                val step = AgentRunRebuilder.toStep(it, index)
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AgentStepCard(index = index, step = step, onClick = { stepDetail = step })
                                    StepFileCards(step)
                                }
                            }
                        }
                    } else {
                        itemsIndexed(t.steps) { idx, step ->
                            // One root per item: several siblings in a lazy item would overlap.
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (t.droppedSteps > 0 && idx == t.droppedAtIndex.coerceIn(0, t.steps.size)) {
                                    DroppedStepsMarker(t.droppedSteps)
                                }
                                AgentStepCard(index = idx, step = step, onClick = { stepDetail = step })
                                StepFileCards(step)
                            }
                        }
                    }
                }
            }
            if (t.finalResult.isNotBlank()) {
                item {
                    TraceDetailCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null,
                                tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.trace_final_result), color = CosmicAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = t.finalResult,
                            color = AiriTheme.onBackground.copy(alpha = 0.85f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    stepDetail?.let { step ->
        StepDetailDialog(step = step, onDismiss = { stepDetail = null })
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.agent_logs_delete_title)) },
            text = { Text(stringResource(R.string.agent_logs_delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.deleteTrace(t)
                    onBack()
                }) { Text(stringResource(R.string.delete), color = failureColor) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun AgentStepCard(index: Int, step: AgentStep, onClick: () -> Unit = {}) {
    val failureColor = traceFailureColor()
    val successColor = if (step.success) traceSuccessColor() else failureColor
    val modelTurn = remember(step) { com.airi.assistant.ai.agent.trace.ModelTurnSteps.view(step) }
    val stepTime = remember(step.timestampMs) {
        step.timestampMs.takeIf { it > 0L }?.let {
            java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.getDefault()).format(java.util.Date(it))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AIRIShapes.md)
            .background(traceCardSurface())
            .border(1.dp, successColor.copy(alpha = 0.25f), AIRIShapes.md)
            .clickable(onClick = onClick)
            .padding(14.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(CosmicAccent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("${index + 1}", color = CosmicAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (modelTurn != null) stringResource(R.string.trace_model_turn_summary, modelTurn.turn ?: (index + 1)) else step.displayName,
                        color = AiriTheme.onBackground.copy(alpha = 0.9f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (modelTurn != null) {
                            listOfNotNull(modelTurn.provider, modelTurn.model).joinToString(" · ").ifBlank { stepTypeLabel(step.type) }
                        } else stepTypeLabel(step.type),
                        color = AiriTheme.outline, fontSize = 10.sp,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (step.durationMs > 0) {
                        Text(
                            text = "${step.durationMs}ms",
                            color = AiriTheme.outline,
                            fontSize = 10.sp
                        )
                    }
                    Icon(
                        if (step.success) Icons.Outlined.CheckCircle else Icons.Outlined.Cancel,
                        contentDescription = null,
                        tint = successColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            if (stepTime != null || step.durationMs > 0L) {
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    stepTime?.let {
                        Text(
                            stringResource(R.string.trace_metadata_step_time, it),
                            color = AiriTheme.onSurfaceVariant,
                            fontSize = 10.sp,
                        )
                    }
                    if (step.durationMs > 0L) {
                        Text(
                            stringResource(R.string.trace_metadata_step_duration, step.durationMs),
                            color = AiriTheme.onSurfaceVariant,
                            fontSize = 10.sp,
                        )
                    }
                }
            }

            if (modelTurn != null && ((modelTurn.promptTokens ?: 0) > 0 || (modelTurn.outputTokens ?: 0) > 0)) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.trace_tokens_value,
                        formatTokenCount(modelTurn.promptTokens ?: 0),
                        formatTokenCount(modelTurn.outputTokens ?: 0),
                    ),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 10.sp,
                )
            }

            // Input params
            if (step.inputParams.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AIRIShapes.xs)
                        .background(AiriTheme.onSurface.copy(alpha = 0.03f))
                        .padding(8.dp)
                ) {
                    Column {
                        Text(stringResource(R.string.trace_input_badge), color = CosmicAccent.copy(alpha = 0.5f), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        step.inputParams.forEach { (k, v) ->
                            Text(
                                text = "$k: $v",
                                color = AiriTheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            // Output
            if (step.outputSummary.isNotBlank() || step.error != null) {
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AIRIShapes.xs)
                        .background(
                            if (step.success) AiriTheme.onSurface.copy(alpha = 0.03f)
                            else failureColor.copy(alpha = 0.05f)
                        )
                        .padding(8.dp)
                ) {
                    Column {
                        Text(
                            text = stringResource(if (step.success) R.string.trace_output_badge else R.string.trace_error_badge),
                            color = if (step.success) CosmicAccent.copy(alpha = 0.5f)
                                    else failureColor.copy(alpha = 0.7f),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = step.error ?: step.outputSummary,
                            color = if (step.success) AiriTheme.onSurface.copy(alpha = 0.7f)
                                    else failureColor.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TraceMetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = AiriTheme.onSurfaceVariant, fontSize = 11.sp)
        Text(value, color = AiriTheme.onBackground, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun TraceDetailCard(content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AIRIShapes.md)
            .background(traceCardSurface())
            .border(1.dp, AiriTheme.outline.copy(alpha = 0.5f), AIRIShapes.md)
            .padding(14.dp)
    ) {
        Column(content = content)
    }
}

/** Upper bound for the text handed to the share sheet; intents with very large extras can fail. */
private const val TRACE_SHARE_MAX_CHARS = 100_000

@Composable
private fun DroppedStepsMarker(dropped: Int) {
    val warningColor = traceWarningColor()
    Text(
        text = pluralStringResource(R.plurals.trace_dropped_steps_marker, dropped, dropped),
        color = warningColor.copy(alpha = 0.9f),
        fontSize = 12.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(AIRIShapes.xs)
            .background(warningColor.copy(alpha = 0.08f))
            .padding(10.dp)
    )
}

/** Shows the file a successful `write_file` step produced, when it is still in the agent files folder. */
@Composable
private fun StepFileCards(step: AgentStep) {
    if (!step.success || step.name != AgentFileWriter.TOOL_NAME) return
    val context = LocalContext.current
    val card = remember(step.inputParams) {
        step.inputParams["filename"]?.let {
            AgentFileCards.fromExistingFile(it, java.io.File(context.filesDir, AgentFileWriter.DIRECTORY_NAME))
        }
    } ?: return
    AgentFileCardsRow(cards = listOf(card))
}

/** Everything the log stored for one step, selectable and copyable. */
@Composable
private fun StepDetailDialog(step: AgentStep, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.agent_logs_copied)
    val text = remember(step) { step.toDetailText() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(step.displayName, fontSize = 16.sp) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    Text(text, fontSize = 12.sp, lineHeight = 17.sp)
                }
                if (step.outputSummary.length >= AgentTraceManager.STEP_OUTPUT_CHARS) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.agent_logs_output_limit_note, AgentTraceManager.STEP_OUTPUT_CHARS),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("trace-step", text))
                Toast.makeText(context, copiedMessage, Toast.LENGTH_SHORT).show()
            }) { Text(stringResource(R.string.agent_logs_copy_cd)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } }
    )
}

/** Localized step-type label; AgentStep.typeLabel stays an English diagnostic string for logs and exports. */
@androidx.compose.runtime.Composable
private fun stepTypeLabel(type: com.airi.assistant.ai.agent.trace.AgentStepType): String = stringResource(
    when (type) {
        com.airi.assistant.ai.agent.trace.AgentStepType.SKILL -> R.string.trace_step_type_skill
        com.airi.assistant.ai.agent.trace.AgentStepType.TOOL -> R.string.trace_step_type_tool
        com.airi.assistant.ai.agent.trace.AgentStepType.TASK_STEP -> R.string.trace_step_type_task_step
        com.airi.assistant.ai.agent.trace.AgentStepType.INTENT -> R.string.trace_step_type_intent
        com.airi.assistant.ai.agent.trace.AgentStepType.PLAN -> R.string.trace_step_type_plan
        com.airi.assistant.ai.agent.trace.AgentStepType.VERIFY -> R.string.trace_step_type_verify
        com.airi.assistant.ai.agent.trace.AgentStepType.MODEL_TURN -> R.string.trace_step_type_model
    },
)
