package com.airi.assistant.ui.screens

import com.airi.assistant.ui.components.rememberConfirmAction
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import com.airi.assistant.ui.theme.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.agent.observability.AgentObservabilityHub.GraphNodeView
import com.airi.assistant.agent.observability.AgentObservabilityHub.ObservabilitySnapshot
import com.airi.assistant.agent.observability.AgentObservabilityHub.TraceSpan
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.domain.event.ExecutionHistoryStore
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.ui.theme.SemanticError
import com.airi.assistant.ui.theme.SemanticSuccess
import com.airi.assistant.ui.theme.SemanticWarn
import com.airi.assistant.ui.theme.AiriTheme.surface
import com.airi.assistant.ui.theme.AiriTheme.surfaceVariant
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.voice.VoicePipelineState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObservabilityScreen(onBack: () -> Unit) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf(stringResource(R.string.obs_events_tab), stringResource(R.string.obs_live_hub), stringResource(R.string.obs_graph), stringResource(R.string.obs_traces), stringResource(R.string.obs_network))

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AiriTheme.background.copy(alpha = 0.65f)),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back), tint = AiriTheme.onBackground)
                    }
                },
                title = {
                    Text(stringResource(R.string.observability), fontWeight = FontWeight.Bold, color = AiriTheme.onBackground, fontSize = 17.sp)
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor   = AiriTheme.background.copy(alpha = 0.5f),
                contentColor     = CosmicAccent
            ) {
                tabs.forEachIndexed { idx, label ->
                    Tab(
                        selected  = selectedTab == idx,
                        onClick   = { selectedTab = idx },
                        text      = {
                            Text(
                                label,
                                fontSize = 12.sp,
                                color    = if (selectedTab == idx) CosmicAccent else AiriTheme.onSurface.copy(alpha = 0.5f)
                            )
                        }
                    )
                }
            }
            when (selectedTab) {
                0 -> EventsTab()
                1 -> LiveHubTab()
                2 -> GraphTab()
                3 -> TracesTab()
                4 -> NetworkTab()
            }
        }
    }
}
@Composable
private fun EventsTab() {
    val askConfirm = rememberConfirmAction()
    val persistedEntries by ServiceLocator.executionHistoryStore.entries.collectAsState()
    val entries = persistedEntries.takeLast(80).reversed()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment     = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.obs_events_count, entries.size),
                color    = AiriTheme.onBackground.copy(alpha = 0.4f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
            IconButton(
                onClick = {
                    askConfirm(R.string.confirm_clear_events_title, R.string.confirm_clear_events_body) { runCatching { ServiceLocator.executionHistoryStore.clear() } }
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.confirm_clear_events_title), tint = AiriTheme.outline, modifier = Modifier.size(18.dp))
            }
        }
        if (entries.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.observability_no_events), color = AiriTheme.outline, fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                modifier         = Modifier.fillMaxSize(),
                contentPadding   = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(entries, key = { it.timestamp }) { entry ->
                    EventCard(entry)
                }
            }
        }
    }
}

@Composable
private fun EventCard(entry: ExecutionHistoryStore.HistoryEntry) {
    val (bg, accent) = when (entry.success) {
        true  -> SemanticSuccessContainer to SemanticSuccess
        false -> SemanticErrorContainer to SemanticError
        null  -> AiriCard to CosmicAccent
    }
    Surface(
        shape = AIRIShapes.xs,
        color = bg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier          = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier              = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        entry.eventType,
                        color      = accent,
                        fontSize   = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        entry.formattedTime,
                        color      = AiriTheme.onBackground.copy(alpha = 0.35f),
                        fontSize   = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (entry.details.isNotBlank()) {
                    Text(
                        entry.details.take(120),
                        color    = AiriTheme.onBackground.copy(alpha = 0.6f),
                        fontSize = 10.sp,
                        maxLines = 2
                    )
                }
            }
        }
    }
}
@Composable
private fun LiveHubTab() {
    val snapshot by ServiceLocator.observabilityHub.snapshot.collectAsState()

    LazyColumn(
        modifier            = Modifier.fillMaxSize(),
        contentPadding      = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            HubCard(title = stringResource(R.string.obs_orchestrator_voice)) {
                MetricRow(stringResource(R.string.obs_orchestrator), snapshot.orchestratorState.name)
                if (snapshot.orchestratorState.name == "RUNNING") {
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress   = (snapshot.orchestratorProgress / 100f).coerceIn(0f, 1f),
                        modifier   = Modifier.fillMaxWidth().height(3.dp),
                        color      = CosmicAccent,
                        trackColor = CosmicAccent.copy(alpha = 0.2f)
                    )
                }
                Spacer(Modifier.height(6.dp))
                MetricRow(stringResource(R.string.obs_voice_state), snapshot.voiceState.name)
                if (snapshot.lastSttLatencyMs > 0L) MetricRow(stringResource(R.string.obs_stt_latency),    "${snapshot.lastSttLatencyMs}ms")
                if (snapshot.lastTtsFirstByteMs > 0L) MetricRow(stringResource(R.string.obs_tts_first_byte),"${snapshot.lastTtsFirstByteMs}ms")
                if (snapshot.perceivedLatencyMs > 0L) MetricRow(stringResource(R.string.obs_perceived_rtt), "${snapshot.perceivedLatencyMs}ms")
                if (snapshot.sessionInterruptions > 0) MetricRow(stringResource(R.string.obs_interruptions), "${snapshot.sessionInterruptions}")
                if (snapshot.sessionVoiceErrors > 0)   MetricRow(stringResource(R.string.obs_voice_errors),  "${snapshot.sessionVoiceErrors}", color = SemanticWarn)
            }
        }
        item {
            HubCard(title = stringResource(R.string.obs_session)) {
                Row(
                    modifier              = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusCountChip(stringResource(R.string.obs_turns),   snapshot.sessionTotalTurns,     CosmicAccent,   Modifier.weight(1f))
                    StatusCountChip(stringResource(R.string.obs_tools),   snapshot.sessionTotalToolCalls,  SemanticSuccess, Modifier.weight(1f))
                    StatusCountChip(stringResource(R.string.obs_tokens),  snapshot.sessionTokensConsumed,  SemanticWarn,   Modifier.weight(1f))
                }
            }
        }
        if (snapshot.agentExecutionCounts.isNotEmpty()) {
            item {
                HubCard(title = stringResource(R.string.obs_agent_executions)) {
                    snapshot.agentExecutionCounts.entries
                        .sortedByDescending { it.value }
                        .forEach { (agentId, count) ->
                            val latency = snapshot.agentLastLatencyMs[agentId]
                            val errCount = snapshot.agentErrorCounts[agentId] ?: 0
                            AgentMetricRow(agentId, count, errCount, latency)
                        }
                }
            }
        }
        if (snapshot.toolCallCounts.isNotEmpty()) {
            item {
                HubCard(title = stringResource(R.string.obs_tool_calls)) {
                    snapshot.toolCallCounts.entries
                        .sortedByDescending { it.value }
                        .take(12)
                        .forEach { (tool, count) ->
                            MetricRow(tool, stringResource(R.string.obs_calls, count))
                        }
                }
            }
        }
        item {
            HubCard(title = stringResource(R.string.obs_memory)) {
                Row(
                    modifier              = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusCountChip(stringResource(R.string.obs_episodic),  snapshot.episodicMemoryEntries,  CosmicAccent,    Modifier.weight(1f))
                    StatusCountChip(stringResource(R.string.obs_semantic),  snapshot.semanticMemoryEntries,  SemanticSuccess, Modifier.weight(1f))
                    StatusCountChip(stringResource(R.string.obs_long_term), snapshot.longTermMemoryEntries,  SemanticWarn,    Modifier.weight(1f))
                }
            }
        }
        item {
            HubCard(title = stringResource(R.string.obs_durable_tasks)) {
                Row(
                    modifier              = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusCountChip(stringResource(R.string.obs_active),    snapshot.durableTasksActive,    CosmicAccent,    Modifier.weight(1f))
                    StatusCountChip(stringResource(R.string.obs_done),      snapshot.durableTasksCompleted, SemanticSuccess, Modifier.weight(1f))
                    StatusCountChip(stringResource(R.string.obs_failed),     snapshot.durableTasksFailed,    SemanticError,   Modifier.weight(1f))
                }
            }
        }
        if (snapshot.recentErrors.isNotEmpty()) {
            item {
                HubCard(title = stringResource(R.string.obs_recent_errors)) {
                    snapshot.recentErrors.takeLast(8).reversed().forEach { err ->
                        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(err.timestampMs))
                        Row(
                            modifier  = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                time,
                                color      = AiriTheme.onBackground.copy(alpha = 0.35f),
                                fontSize   = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier   = Modifier.width(54.dp)
                            )
                            Column {
                                Text(err.agentId, color = SemanticError, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                Text(err.reason.take(100), color = AiriTheme.onSurfaceVariant, fontSize = 9.sp)
                            }
                        }
                    }
                }
            }
        }
        if (snapshot.registeredAgents.isNotEmpty()) {
            item {
                HubCard(title = stringResource(R.string.obs_registered_agents, snapshot.registeredAgents.size)) {
                    snapshot.registeredAgents.forEach { cap ->
                        MetricRow(cap.displayName, cap.agentId, color = AiriTheme.onBackground.copy(alpha = 0.75f))
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String, color: Color = AiriTheme.onSurface.copy(alpha = 0.65f)) {
    Row(
        modifier              = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment     = Alignment.CenterVertically
    ) {
        Text(label, color = AiriTheme.onSurfaceVariant.copy(alpha = 0.45f), fontSize = 11.sp)
        Text(value, color = color, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun AgentMetricRow(agentId: String, executions: Int, errors: Int, lastLatencyMs: Long?) {
    Row(
        modifier              = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment     = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(agentId, color = AiriTheme.onBackground.copy(alpha = 0.75f), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            if (errors > 0) Text(stringResource(R.string.obs_error_count, errors, if (errors > 1) "s" else ""), color = SemanticError, fontSize = 9.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(stringResource(R.string.obs_runs_count, executions), color = CosmicAccent, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            if (lastLatencyMs != null) Text(stringResource(R.string.obs_latency_ms, lastLatencyMs), color = AiriTheme.outline, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        }
    }
}
@Composable
private fun GraphTab() {
    val snapshot by ServiceLocator.observabilityHub.snapshot.collectAsState()
    val graph = snapshot.graphSnapshot

    LazyColumn(
        modifier            = Modifier.fillMaxSize(),
        contentPadding      = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            HubCard(title = stringResource(R.string.obs_plan_graph)) {
                if (graph == null) {
                    Text(stringResource(R.string.observability_no_graph), color = AiriTheme.outline, fontSize = 12.sp)
                } else {
                    Column {
                        Text(
                            graph.description.take(80),
                            color      = AiriTheme.onBackground.copy(alpha = 0.7f),
                            fontSize   = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier              = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatusCountChip(stringResource(R.string.obs_done),    graph.doneNodes,    SemanticSuccess, Modifier.weight(1f))
                            StatusCountChip(stringResource(R.string.obs_failed), graph.failedNodes, SemanticError, Modifier.weight(1f))
                            StatusCountChip(stringResource(R.string.obs_skipped), graph.skippedNodes, SemanticWarn, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress   = graph.completionFraction.coerceIn(0f, 1f),
                            modifier   = Modifier.fillMaxWidth().height(4.dp),
                            color      = CosmicAccent,
                            trackColor = CosmicAccent.copy(alpha = 0.2f)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${(graph.completionFraction * 100).toInt()}% · ${graph.doneNodes + graph.skippedNodes}/${graph.totalNodes} nodes",
                            color      = AiriTheme.onBackground.copy(alpha = 0.4f),
                            fontSize   = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
        if (graph != null) {
            items(graph.nodes, key = { it.id }) { node ->
                GraphNodeCard(node)
            }
        }
    }
}

@Composable
private fun GraphNodeCard(node: com.airi.assistant.agent.planning.GoalNode) {
    val status = node.status.name
    val (bg, fg) = when (status) {
        "DONE"       -> SemanticSuccessContainer to SemanticSuccess
        "RUNNING"    -> AiriCard to CosmicAccent
        "FAILED"     -> SemanticErrorContainer to SemanticError
        "RECOVERING" -> SemanticWarnContainer to SemanticWarn
        "SKIPPED"    -> AiriCard to AiriTheme.onSurface.copy(alpha = 0.45f)
        else         -> AiriCard to AiriTheme.onSurface.copy(alpha = 0.65f)
    }
    Surface(shape = AIRIShapes.sm, color = bg, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier              = Modifier.fillMaxWidth()
            ) {
                Text(node.description, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(status, color = fg, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.obs_action) + ": ${node.activeAction}", color = AiriTheme.onSurfaceVariant, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            if (node.dependsOn.isNotEmpty()) {
                Text(stringResource(R.string.obs_depends) + ": ${node.dependsOn.joinToString()}", color = AiriTheme.onSurfaceVariant, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            }
            if (node.failReason != null) {
                Text(stringResource(R.string.obs_error) + ": ${node.failReason}", color = SemanticError.copy(alpha = 0.8f), fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            }
            if (node.attempts > 0) {
                Text(stringResource(R.string.obs_attempts) + ": ${node.attempts}", color = AiriTheme.outline, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
            }
            Text(stringResource(R.string.obs_recovery) + ": ${node.recoveryBranch::class.simpleName}", color = AiriTheme.outline, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        }
    }
}
@Composable
private fun TracesTab() {
    val snapshot by ServiceLocator.observabilityHub.snapshot.collectAsState()
    val spans    = snapshot.completedSpans.asReversed()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier              = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment     = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.obs_spans_count, spans.size, snapshot.activeSpanCount),
                color      = AiriTheme.onBackground.copy(alpha = 0.4f),
                fontSize   = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }

        if (spans.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.observability_no_spans), color = AiriTheme.outline, fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                modifier            = Modifier.fillMaxSize(),
                contentPadding      = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(spans, key = { it.spanId }) { span ->
                    TraceSpanCard(span)
                }
            }
        }
    }
}

@Composable
private fun TraceSpanCard(span: TraceSpan) {
    var expanded by remember { mutableStateOf(false) }
    val accent = if (span.success) SemanticSuccess else SemanticError
    val bg     = if (span.success) SemanticSuccessContainer else SemanticErrorContainer

    Surface(
        shape    = AIRIShapes.xs,
        color    = bg,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .animateContentSize()
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier              = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment     = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        span.name,
                        color      = AiriTheme.onBackground.copy(alpha = 0.85f),
                        fontSize   = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines   = if (expanded) Int.MAX_VALUE else 1
                    )
                }
                span.durationMs?.let {
                    Text(
                        "${it}ms",
                        color      = accent,
                        fontSize   = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
            if (expanded && span.attributes.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                span.attributes.forEach { (k, v) ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "$k: ",
                            color      = AiriTheme.onBackground.copy(alpha = 0.35f),
                            fontSize   = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            v.take(120),
                            color      = AiriTheme.onBackground.copy(alpha = 0.65f),
                            fontSize   = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
            if (span.parentSpanId != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.obs_parent, span.parentSpanId),
                    color      = AiriTheme.onBackground.copy(alpha = 0.25f),
                    fontSize   = 9.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}
@Composable
private fun HubCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape    = AIRIShapes.md,
        color    = AiriTheme.surfaceVariant
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                title.uppercase(),
                color       = CosmicAccent,
                fontSize    = 10.sp,
                fontWeight  = FontWeight.Bold,
                fontFamily  = FontFamily.Monospace,
                letterSpacing = 1.sp
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun StatusCountChip(label: String, count: Int, color: Color, modifier: Modifier) {
    Surface(modifier = modifier, shape = AIRIShapes.xs, color = AiriTheme.surfaceVariant) {
        Column(
            modifier             = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment  = Alignment.CenterHorizontally
        ) {
            Text(label, color = AiriTheme.onSurfaceVariant.copy(alpha = 0.45f), fontSize = 9.sp)
            Text(
                "$count",
                color      = if (count > 0) color else AiriTheme.onSurface.copy(alpha = 0.3f),
                fontWeight = FontWeight.Bold,
                fontSize   = 14.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}
@Composable
private fun NetworkTab() {
    var stats by remember { mutableStateOf<com.airi.assistant.execution.backend.CloudBackend.NetworkStats?>(null) }
    LaunchedEffect(Unit) {
        while (isActive) {
            stats = com.airi.assistant.execution.backend.CloudBackend.globalStats()
            delay(2_000)
        }
    }
    val s = stats
    androidx.compose.foundation.layout.Column(
        modifier = androidx.compose.ui.Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            stringResource(R.string.obs_network_traffic),
            fontSize = 13.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            color = CosmicAccent
        )
        if (s == null) {
            Text(stringResource(R.string.loading), fontSize = 13.sp, color = AiriTheme.onSurfaceVariant)
        } else {
            NetworkStatRow(stringResource(R.string.obs_total_requests), s.requestCount.toString())
            NetworkStatRow(stringResource(R.string.obs_errors), s.errorCount.toString())
            NetworkStatRow(stringResource(R.string.obs_avg_latency), "${s.avgLatencyMs} ms")
            val errorRate = if (s.requestCount > 0) {
                "%.1f%%".format(s.errorCount * 100.0 / s.requestCount)
            } else "—"
            NetworkStatRow(stringResource(R.string.obs_error_rate), errorRate)
        }
    }
}

@Composable
private fun NetworkStatRow(label: String, value: String) {
    Surface(
        shape = AIRIShapes.sm,
        color = AiriTheme.surface,
        modifier = androidx.compose.ui.Modifier.fillMaxWidth()
    ) {
        androidx.compose.foundation.layout.Row(
            modifier = androidx.compose.ui.Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, fontSize = 13.sp, color = AiriTheme.onSurfaceVariant)
            Text(value, fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                color = AiriTheme.onBackground)
        }
    }
}
