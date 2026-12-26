package com.airi.assistant.ui.screens

import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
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
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.crash.RuntimeHealthMonitor
import com.airi.assistant.ui.activity.AgentActivityBus
import com.airi.assistant.ui.activity.ActivityFeedCategoryIcon
import com.airi.assistant.ui.theme.*
import com.airi.assistant.ui.theme.AiriTheme
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R
import com.airi.assistant.connector.api.LlmCertPins
import com.airi.assistant.developer.database.DatabaseLabManager
import com.airi.assistant.memory.AiriDatabase
import kotlinx.coroutines.launch

/**
 * DeveloperCenterScreen — AIRI internal tooling dashboard.
 *
 * Tabs:
 *  1. Runtime     — orchestration/agent activity, execution bus state
 *  2. Connectors  — health states for all registered connectors
 *  3. Memory      — token usage, cache size, embedding count
 *  4. Diagnostics — latest diagnostic report from AiriDiagnosticEngine
 *  5. Health      — RuntimeHealthMonitor live report ()
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeveloperCenterScreen(onBack: () -> Unit) {
    val tabs = listOf(
        stringResource(R.string.dev_tab_runtime), stringResource(R.string.dev_tab_connectors),
        stringResource(R.string.dev_tab_memory), stringResource(R.string.dev_tab_diagnostics),
        stringResource(R.string.dev_tab_health), stringResource(R.string.dev_tab_audit),
        stringResource(R.string.dev_tab_profiler), stringResource(R.string.dev_tab_database)
    )
    var selectedTab by remember { mutableStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.developer_center_title), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = AiriTheme.onBackground) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        },
        containerColor = AiriTheme.background
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor   = Color.Transparent,
                contentColor     = CosmicAccent,
                divider = { Divider(color = AiriTheme.outline) }
            ) {
                tabs.forEachIndexed { idx, label ->
                    Tab(
                        selected = selectedTab == idx,
                        onClick  = { selectedTab = idx },
                        text = { Text(label, fontSize = 12.sp, color = if (selectedTab == idx) CosmicAccent else AiriTheme.onSurface.copy(0.45f)) }
                    )
                }
            }

            when (selectedTab) {
                0 -> RuntimeTab()
                1 -> ConnectorsTab()
                2 -> MemoryTab()
                3 -> DiagnosticsTab()
                4 -> HealthTab()
                5 -> AuditLogTab()
                6 -> ProfilerTab()
                7 -> DatabaseLabTab()
            }
        }
    }
}
@Composable
private fun RuntimeTab() {
    val events by AgentActivityBus.recentEvents.collectAsStateWithLifecycle()
    val busState by com.airi.assistant.core.ExecutionStatusBus.status.collectAsStateWithLifecycle()
    val registeredAgents = remember { com.airi.assistant.agent.subagent.SubAgentRegistry.getAll() }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {

        DevCard(title = stringResource(R.string.dev_execution_bus)) {
            DevRow(stringResource(R.string.dev_stage),  busState.executionStage.name)
            DevRow(stringResource(R.string.dev_action), busState.currentAction.take(60).ifBlank { "—" })
            DevRow(stringResource(R.string.dev_goal),   busState.activeGoalDescription.take(60).ifBlank { "—" })
            DevRow(stringResource(R.string.dev_retries),busState.retryCount.toString())
        }

        DevCard(title = stringResource(R.string.dev_registered_agents, registeredAgents.size)) {
            registeredAgents.forEach { agent ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 3.dp)) {
                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(SemanticSuccess))
                    Text(agent.capability.agentId, fontSize = 12.sp, color = AiriTheme.onBackground.copy(alpha = 0.8f), modifier = Modifier.weight(1f))
                    Text(agent.capability.description.take(40), fontSize = 10.sp, color = AiriTheme.onSurfaceVariant.copy(alpha = 0.35f))
                }
            }
        }

        DevCard(title = stringResource(R.string.dev_recent_activity)) {
            events.take(10).forEach { event ->
                Row(modifier = Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ActivityFeedCategoryIcon(event.category, Modifier.size(14.dp))
                    Text(event.message.take(80), fontSize = 10.sp, color = AiriTheme.onSurfaceVariant, lineHeight = 14.sp, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
@Composable
private fun ConnectorsTab() {
    val healthSummary by ServiceLocator.connectorHealthMonitor.healthSummary.collectAsStateWithLifecycle()

    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
        contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Surface(shape = AIRIShapes.md, color = AiriTheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(modifier = Modifier.size(9.dp).clip(CircleShape)
                        .background(if (LlmCertPins.PINNING_ENABLED) SemanticSuccess else AiriTheme.outline))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.dev_cert_pinning), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AiriTheme.onBackground)
                        Text(
                            stringResource(
                                if (LlmCertPins.PINNING_ENABLED) {
                                    R.string.dev_cert_pinning_active
                                } else {
                                    R.string.dev_cert_pinning_deferred
                                }
                            ),
                            fontSize = 11.sp,
                            color = if (LlmCertPins.PINNING_ENABLED) SemanticSuccess.copy(0.8f) else AiriTheme.onSurfaceVariant
                        )
                    }
                    Text(stringResource(R.string.dev_cert_pins), fontSize = 10.sp, color = AiriTheme.outline.copy(alpha = 0.25f), fontFamily = FontFamily.Monospace)
                }
            }
        }

        items(healthSummary, key = { it.connectorId }) { entry ->
            Surface(shape = AIRIShapes.md, color = AiriTheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(modifier = Modifier.size(9.dp).clip(CircleShape)
                        .background(if (entry.isConnected && entry.isHealthy) SemanticSuccess else SemanticError))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AiriTheme.onBackground)
                        Text(
                            if (entry.isConnected && entry.isHealthy) stringResource(R.string.dev_online) else (entry.errorMessage?.take(50) ?: if (entry.isConnected) stringResource(R.string.dev_needs_attention) else stringResource(R.string.dev_offline)),
                            fontSize = 11.sp,
                            color = if (entry.isConnected && entry.isHealthy) SemanticSuccess.copy(0.8f) else SemanticError.copy(0.7f)
                        )
                    }
                    Text(entry.connectorId, fontSize = 10.sp, color = AiriTheme.outline.copy(alpha = 0.25f), fontFamily = FontFamily.Monospace)
                }
            }
        }
        if (healthSummary.isEmpty()) {
            item { Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.developer_no_connector_health), color = AiriTheme.onSurfaceVariant.copy(alpha = 0.3f), fontSize = 13.sp) }
            }
        }
    }
}
@Composable
private fun MemoryTab() {
    val runtime  = Runtime.getRuntime()
    val usedMb   = (runtime.totalMemory() - runtime.freeMemory()) / 1_048_576L
    val maxMb    = runtime.maxMemory() / 1_048_576L
    val usedPct  = (usedMb.toFloat() / maxMb * 100).toInt()

    var memoryCount    by remember { mutableStateOf<Int?>(null) }
    var sessionCount   by remember { mutableStateOf<Int?>(null) }
    var embeddingReady by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val mgr = com.airi.assistant.core.ServiceLocator.memoryManager
                memoryCount    = mgr.getMessageCount()
                sessionCount   = mgr.getAllSessions().size
                embeddingReady = mgr.isSemanticMemoryReady()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {

        DevCard(title = stringResource(R.string.dev_ai_memory)) {
            DevRow(stringResource(R.string.dev_messages_stored), memoryCount?.toString() ?: "loading…")
            DevRow(stringResource(R.string.dev_sessions),        sessionCount?.toString() ?: "loading…")
            DevRow(stringResource(R.string.dev_semantic_search), when (embeddingReady) {
                true  -> stringResource(R.string.dev_embedding_active)
                false -> stringResource(R.string.dev_embedding_inactive)
                null  -> "loading…"
            })
        }

        DevCard(title = stringResource(R.string.dev_jvm_heap)) {
            DevRow(stringResource(R.string.dev_used),   "$usedMb MB ($usedPct%)")
            DevRow(stringResource(R.string.dev_max),    "$maxMb MB")
            DevRow(stringResource(R.string.dev_free),   "${runtime.freeMemory() / 1_048_576L} MB")
            LinearProgressIndicator(
                progress   = usedPct / 100f,
                modifier   = Modifier.fillMaxWidth().padding(top = 6.dp),
                color      = if (usedPct > 80) SemanticError else CosmicAccent,
                trackColor = AiriTheme.onSurface.copy(0.1f)
            )
        }
    }
}
@Composable
private fun DiagnosticsTab() {
    var report  by remember { mutableStateOf<com.airi.assistant.domain.diagnostics.DiagnosticsRunner.DiagnosticsReport?>(null) }
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        running = true
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            report = com.airi.assistant.domain.diagnostics.DiagnosticsRunner.runDiagnostics()
        }
        running = false
    }
    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.developer_diagnostics), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground)
            if (running) Text(stringResource(R.string.developer_running), fontSize = 11.sp, color = AiriTheme.onSurfaceVariant)
            else report?.let { r ->
                Text(if (r.allPassed) stringResource(R.string.dev_all_passed) else stringResource(R.string.dev_failed_count, r.results.count { !it.passed }),
                    fontSize = 11.sp, color = if (r.allPassed) SemanticSuccess else SemanticError)
            }
        }
        report?.results?.forEach { test ->
            Surface(shape = AIRIShapes.xs, color = if (test.passed) AiriCard else AiriCard, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (test.passed) "" else "", fontSize = 12.sp, color = if (test.passed) SemanticSuccess else SemanticError, fontWeight = FontWeight.Bold)
                        Text(test.name, fontSize = 11.sp, color = AiriTheme.onBackground, fontWeight = FontWeight.Medium)
                    }
                    Text(test.detail, fontSize = 10.sp, color = AiriTheme.onSurfaceVariant, lineHeight = 13.sp, modifier = Modifier.padding(start = 18.dp))
                }
            }
        } ?: if (!running) Text(stringResource(R.string.developer_no_results), fontSize = 12.sp, color = AiriTheme.onSurfaceVariant) else Unit
    }
}
@Composable
private fun HealthTab() {
    val health by ServiceLocator.runtimeHealthMonitor.health.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = AIRIShapes.md,
            color = if (health.isHealthy) AiriCard else AiriCard,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(modifier = Modifier.size(12.dp).clip(CircleShape)
                    .background(if (health.isHealthy) SemanticSuccess else SemanticError))
                Text(
                    if (health.isHealthy) stringResource(R.string.dev_runtime_healthy) else stringResource(R.string.dev_runtime_degraded),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (health.isHealthy) SemanticSuccess else SemanticError
                )
            }
        }
        DevCard(title = stringResource(R.string.dev_resources)) {
            DevRow(stringResource(R.string.dev_heap_available),
                if (health.heapAvailableMb >= 0) "${health.heapAvailableMb} MB" else "—")
            DevRow(stringResource(R.string.dev_disk_free),
                if (health.diskFreeMb >= 0) "${health.diskFreeMb} MB" else "—")
            DevRow(stringResource(R.string.dev_network), if (health.networkConnected) " Online" else " Offline")
            if (health.lowMemoryWarning) {
                Text(stringResource(R.string.dev_low_heap), fontSize = 11.sp, color = SemanticError,
                    modifier = Modifier.padding(top = 4.dp))
            }
            if (health.lowDiskWarning) {
                Text(stringResource(R.string.dev_low_disk), fontSize = 11.sp, color = SemanticError,
                    modifier = Modifier.padding(top = 2.dp))
            }
        }
        DevCard(title = stringResource(R.string.dev_session)) {
            val ageMin = health.sessionAgeMs / 60_000L
            DevRow(stringResource(R.string.dev_session_age), "${ageMin} min")
            if (health.sessionAgeWarning) {
                Text(stringResource(R.string.dev_long_session), fontSize = 11.sp,
                    color = Color(0xFFFFB340), modifier = Modifier.padding(top = 2.dp))
            }
        }
        DevCard(title = stringResource(R.string.dev_coroutines)) {
            DevRow(stringResource(R.string.dev_live_coroutines), health.liveCoroutineCount.toString())
            if (health.orphanCoroutineWarning) {
                Text(stringResource(R.string.dev_potential_orphans, health.orphanKeys.take(3).joinToString()),
                    fontSize = 11.sp, color = SemanticError, modifier = Modifier.padding(top = 2.dp))
            } else {
                Text(stringResource(R.string.dev_no_orphans), fontSize = 11.sp, color = SemanticSuccess,
                    modifier = Modifier.padding(top = 2.dp))
            }
        }
        DevCard(title = stringResource(R.string.dev_agent_tasks)) {
            DevRow(stringResource(R.string.dev_stuck_agents), health.stuckAgentCount.toString())
            if (health.stuckAgentCount > 0) {
                Text(stringResource(R.string.dev_stuck, health.stuckAgentIds.take(3).joinToString()),
                    fontSize = 11.sp, color = SemanticError, modifier = Modifier.padding(top = 2.dp))
            } else {
                Text(stringResource(R.string.dev_all_agents), fontSize = 11.sp, color = SemanticSuccess,
                    modifier = Modifier.padding(top = 2.dp))
            }
        }
        DevCard(title = stringResource(R.string.dev_event_bus)) {
            if (health.eventBusSaturated) {
                Text(stringResource(R.string.dev_bus_saturated),
                    fontSize = 11.sp, color = SemanticError)
            } else {
                Text(stringResource(R.string.dev_bus_normal), fontSize = 11.sp, color = SemanticSuccess)
            }
        }
        val throttleLevel by ServiceLocator.systemHealthCoordinator.throttleLevel
            .collectAsStateWithLifecycle()
        val isEmergency = ServiceLocator.systemHealthCoordinator.isEmergency
        val budgetFraction = ServiceLocator.systemHealthCoordinator.contextBudgetFactor
        DevCard(title = stringResource(R.string.dev_thermal_throttle)) {
            DevRow(stringResource(R.string.dev_throttle_level), throttleLevel.name)
            DevRow(stringResource(R.string.dev_context_budget),  "${(budgetFraction * 100).toInt()}%")
            DevRow(stringResource(R.string.dev_emergency_stop),  if (isEmergency) " YES" else " No")
            if (isEmergency) {
                Text(
                    stringResource(R.string.dev_emergency_active),
                    fontSize = 11.sp,
                    color    = SemanticError,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Text(
            stringResource(R.string.dev_last_check, java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(health.timestampMs))),
            fontSize = 10.sp,
            color = AiriTheme.onSurfaceVariant.copy(alpha = 0.35f),
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}
@Composable
private fun AuditLogTab() {
    var entries by remember { mutableStateOf<List<com.airi.assistant.memory.entity.AuditLogEntity>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        // IO fetch — do NOT write Compose state inside withContext(IO); assign on caller.
        val fetched = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { ServiceLocator.auditRepository.getRecent(limit = 100) }.getOrNull()
        }
        if (fetched != null) entries = fetched   // main thread — safe Compose state write
        loading = false
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (loading) {
            item {
                Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CosmicAccent, modifier = Modifier.size(24.dp))
                }
            }
        } else if (entries.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.dev_no_audit_events), color = AiriTheme.onSurfaceVariant.copy(0.35f), fontSize = 13.sp)
                }
            }
        } else {
            items(entries, key = { it.id }) { entry ->
                Surface(
                    shape = AIRIShapes.xs,
                    color = AiriTheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                entry.tag.take(24),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CosmicAccent,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                                    .format(java.util.Date(entry.timestampMs)),
                                fontSize = 9.sp,
                                color = AiriTheme.outline.copy(0.4f),
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Text(
                            "[${entry.level}] ${entry.message.take(120)}",
                            fontSize = 10.sp,
                            color = AiriTheme.onSurfaceVariant,
                            lineHeight = 13.sp
                        )
                    }
                }
            }
        }
    }
}
@Composable
private fun DatabaseLabTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember {
        DatabaseLabManager(
            database = AiriDatabase.getDatabase(context),
            auditRepository = ServiceLocator.auditRepository
        )
    }
    var query by remember { mutableStateOf("SELECT name, type FROM sqlite_master WHERE type = 'table' ORDER BY name") }
    var execution by remember { mutableStateOf<DatabaseLabManager.Execution?>(null) }
    var running by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DevCard(title = stringResource(R.string.dev_database_lab)) {
            Text(
                stringResource(R.string.dev_database_description),
                fontSize = 11.sp,
                color = AiriTheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                label = { Text(stringResource(R.string.dev_readonly_sql)) },
                supportingText = { Text(stringResource(R.string.dev_sql_hint)) },
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                enabled = !running
            )
            Button(
                onClick = {
                    scope.launch {
                        running = true
                        execution = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            manager.executeReadOnly(query)
                        }
                        running = false
                    }
                },
                enabled = !running,
                modifier = Modifier.align(Alignment.End)
            ) {
                if (running) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.dev_run_query))
            }
        }

        when (val result = execution) {
            is DatabaseLabManager.Execution.Success -> {
                DevCard(title = stringResource(R.string.dev_result_summary, result.result.rows.size, result.result.elapsedMs)) {
                    if (result.result.truncated) {
                        Text(stringResource(R.string.dev_result_limited), fontSize = 11.sp, color = Color(0xFFFFB340))
                    }
                    Text(
                        result.result.columns.joinToString(" | "),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = CosmicAccent
                    )
                    result.result.rows.forEach { row ->
                        Text(
                            row.joinToString(" | "),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = AiriTheme.onSurfaceVariant,
                            maxLines = 3
                        )
                    }
                    if (result.result.rows.isEmpty()) {
                        Text(stringResource(R.string.dev_no_rows), fontSize = 11.sp, color = AiriTheme.onSurfaceVariant)
                    }
                }
            }
            is DatabaseLabManager.Execution.Rejected -> DevCard(title = stringResource(R.string.dev_query_blocked)) {
                Text(result.reason, fontSize = 11.sp, color = SemanticError)
            }
            is DatabaseLabManager.Execution.Failed -> DevCard(title = stringResource(R.string.dev_query_failed)) {
                Text(result.reason, fontSize = 11.sp, color = SemanticError)
            }
            null -> Unit
        }
    }
}

@Composable
private fun DevCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = AIRIShapes.md, color = AiriTheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CosmicAccent)
            Divider(color = AiriTheme.outline.copy(0.5f), modifier = Modifier.padding(bottom = 2.dp))
            content()
        }
    }
}

@Composable
private fun DevRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 11.sp, color = AiriTheme.onSurfaceVariant.copy(alpha = 0.45f))
        Text(value, fontSize = 11.sp, color = AiriTheme.onBackground.copy(alpha = 0.85f), fontFamily = FontFamily.Monospace)
    }
}
// Renders RuntimeProfiler data on the developer diagnostics tab.
@Composable
private fun ProfilerTab() {
    val report by ServiceLocator.runtimeProfiler.reportFlow.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Latency summary card
        item {
            DevCard(stringResource(R.string.dev_profiler_latency)) {
                if (report.buckets.isEmpty()) {
                    Text(stringResource(R.string.dev_no_profiling_data),
                        fontSize = 11.sp, color = AiriTheme.onSurfaceVariant.copy(0.5f))
                } else {
                    report.buckets.take(8).forEach { b ->
                        Column(modifier = Modifier.padding(bottom = 4.dp)) {
                            Text(b.key, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = AiriTheme.onBackground)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                listOf("avg" to "${b.avgMs}ms", "p95" to "${b.p95Ms}ms", "max" to "${b.maxMs}ms", "n" to "${b.count}")
                                    .forEach { (l, v) ->
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(v, fontSize = 11.sp, color = AiriTheme.onBackground.copy(0.85f), fontFamily = FontFamily.Monospace)
                                            Text(l, fontSize = 9.sp, color = AiriTheme.outline.copy(0.45f))
                                        }
                                    }
                            }
                        }
                    }
                }
            }
        }

        // Flow pressure card
        item {
            DevCard(stringResource(R.string.dev_flow_backpressure)) {
                DevRow(stringResource(R.string.dev_dropped_events), report.droppedEventCount.toString())
                DevRow(stringResource(R.string.dev_pressure_warnings), report.flowPressureWarnings.toString())
                DevRow(stringResource(R.string.dev_slow_calls), report.slowCallCount.toString())
            }
        }

        // Slow calls list
        val slowBuckets = report.buckets.filter { it.maxMs > 500 }
        if (slowBuckets.isNotEmpty()) {
            item {
                DevCard(stringResource(R.string.dev_slow_calls_title)) {
                    slowBuckets.take(20).forEach { b ->
                        DevRow(b.key, "max ${b.maxMs}ms • avg ${b.avgMs}ms")
                    }
                }
            }
        }

        item {
            Text(stringResource(R.string.dev_refresh_hint),
                fontSize = 10.sp, color = AiriTheme.outline.copy(0.3f),
                modifier = Modifier.padding(top = 4.dp))
        }
    }
}
