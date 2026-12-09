package com.airi.assistant.ui.activity

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.SemanticError
import com.airi.assistant.ui.theme.SemanticSuccess
import java.util.concurrent.TimeUnit

/** Four observable execution signals used by the task-information UX. */
data class TaskActivityMetrics(
    val pagesViewed: Int = 0,
    val commandsExecuted: Int = 0,
    val apiCalls: Int = 0,
    val filesCreated: Int = 0,
    val scopedEvents: List<ActivityEvent> = emptyList(),
) {
    val satisfiedConditions: Int
        get() = listOf(pagesViewed, commandsExecuted, apiCalls, filesCreated).count { it > 0 }

    /** The panel is deliberately quiet until two different kinds of work occurred. */
    val isEligible: Boolean
        get() = satisfiedConditions >= 2
}

/** Request-bound information shown beside the execution evidence. */
data class TaskInfoSnapshot(
    val goal: String = "",
    val taskType: String = "",
    val requestedOutcome: String = "",
    val confidencePercent: Int = 0,
    val capabilities: List<String> = emptyList(),
    val constraints: List<String> = emptyList(),
    val missingInformation: List<String> = emptyList(),
    val subtasks: List<String> = emptyList(),
    val currentAction: String = "",
    val completedSteps: Int = 0,
    val totalSteps: Int = 0,
) {
    val hasUnderstanding: Boolean
        get() = goal.isNotBlank() || taskType.isNotBlank() || requestedOutcome.isNotBlank()
}

/**
 * Projects the shared activity bus into user-facing task signals.
 * Events without an owning execution are excluded, preventing old sessions or
 * background connector health notices from unlocking the current task panel.
 */
fun taskActivityMetrics(
    events: List<ActivityEvent>,
    executionId: String?,
): TaskActivityMetrics {
    val owner = executionId?.takeIf { it.isNotBlank() } ?: return TaskActivityMetrics()
    val scoped = events.filter { it.executionId == owner }
    fun normalizedMessages(predicate: (String) -> Boolean): Int = scoped
        .asSequence()
        .filter { predicate(it.message.lowercase()) }
        .map { it.message.trim().lowercase() }
        .distinct()
        .count()

    val pages = scoped.filter { it.machineTag == "page_viewed" }
        .map { it.message.trim().lowercase() }.distinct().count().coerceAtLeast(
        normalizedMessages { message ->
            message.contains("search") || message.contains("fetch") ||
                message.contains("page") || message.contains("browser") ||
                message.contains("navigate") || message.contains("url") || message.contains("صفحة")
        }
    )
    val commands = scoped
        .filter { it.machineTag == "command_executed" || it.category == ActivityCategory.SANDBOX }
        .filterNot { it.message.contains("session created", ignoreCase = true) || it.message.contains("session closed", ignoreCase = true) }
        .map { it.message.trim().lowercase() }
        .distinct()
        .count()
    val api = scoped
        .filter { it.category == ActivityCategory.CONNECTOR }
        .filterNot { it.message.contains("unavailable", ignoreCase = true) }
        .map { it.message.trim().lowercase() }
        .distinct()
        .count()
    val files = scoped.filter { it.machineTag == "file_created" }
        .map { it.message.trim().lowercase() }.distinct().count().coerceAtLeast(
        normalizedMessages { message ->
            message.contains("artifact") || message.contains("file") ||
                message.contains("saved") || message.contains("write") || message.contains("ملف")
        }
    )
    return TaskActivityMetrics(pages, commands, api, files, scoped)
}

/** Compact top-bar trigger. It always offers exactly two actions. */
@Composable
fun TaskInfoMenu(
    metrics: TaskActivityMetrics,
    hasTaskContext: Boolean = metrics.isEligible,
    onSearch: () -> Unit,
    onTaskInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box(modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = stringResource(R.string.task_info_title),
                tint = AiriTheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(AiriTheme.surfaceVariant, AIRIShapes.md),
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_search), color = AiriTheme.onBackground) },
                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = AiriTheme.onSurfaceVariant) },
                onClick = { expanded = false; onSearch() },
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text(stringResource(R.string.task_info_title), color = AiriTheme.onBackground)
                        if (!hasTaskContext) {
                            Text(
                                stringResource(R.string.task_info_locked_hint),
                                color = AiriTheme.onSurfaceVariant,
                                fontSize = 10.sp,
                            )
                        }
                    }
                },
                leadingIcon = { Icon(Icons.Outlined.Analytics, null, tint = AiriTheme.onSurfaceVariant) },
                enabled = hasTaskContext,
                onClick = { expanded = false; onTaskInfo() },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskInfoBottomSheet(
    isWorking: Boolean,
    executionId: String?,
    taskInfo: TaskInfoSnapshot = TaskInfoSnapshot(),
    onDismiss: () -> Unit,
) {
    val events by AgentActivityBus.recentEvents.collectAsStateWithLifecycle()
    val metrics = remember(events, executionId) { taskActivityMetrics(events, executionId) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val started = metrics.scopedEvents.minOfOrNull { it.timestampMs }
    val elapsed = started?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) } ?: 0L
    val cards = listOf(
        TaskMetric(Icons.Outlined.Description, stringResource(R.string.task_metric_pages), metrics.pagesViewed),
        TaskMetric(Icons.Outlined.Terminal, stringResource(R.string.task_metric_tools), metrics.commandsExecuted),
        TaskMetric(Icons.Outlined.Cloud, stringResource(R.string.task_metric_api), metrics.apiCalls),
        TaskMetric(Icons.Outlined.FolderOpen, stringResource(R.string.task_metric_files), metrics.filesCreated),
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = AiriTheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.AutoAwesome, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(stringResource(R.string.task_info_title), color = AiriTheme.onSurface, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text(if (isWorking) stringResource(R.string.task_info_status_running) else stringResource(R.string.task_info_status_finished), color = if (isWorking) SemanticError else SemanticSuccess, fontSize = 12.sp)
                }
                TextButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, stringResource(R.string.cd_close), tint = AiriTheme.onSurfaceVariant) }
            }
            if (taskInfo.hasUnderstanding) {
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier.fillMaxWidth().background(AiriTheme.surfaceVariant, RoundedCornerShape(18.dp)).padding(14.dp)
                ) {
                    Text(stringResource(R.string.task_info_understanding), color = AiriTheme.onSurface, fontWeight = FontWeight.SemiBold)
                    if (taskInfo.goal.isNotBlank()) {
                        Text(taskInfo.goal.replace('_', ' '), color = AiriTheme.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
                    }
                    val classification = listOf(taskInfo.taskType, taskInfo.requestedOutcome).filter(String::isNotBlank).joinToString(" · ")
                    if (classification.isNotBlank()) Text(classification, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
                    if (taskInfo.confidencePercent > 0) Text(stringResource(R.string.task_info_confidence, taskInfo.confidencePercent), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
                    if (taskInfo.capabilities.isNotEmpty()) Text(taskInfo.capabilities.joinToString("، "), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    if (taskInfo.missingInformation.isNotEmpty()) Text(stringResource(R.string.task_info_missing, taskInfo.missingInformation.joinToString("، ")), color = SemanticError, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
            if (taskInfo.subtasks.isNotEmpty() || taskInfo.totalSteps > 0) {
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier.fillMaxWidth().background(AiriTheme.surfaceVariant, RoundedCornerShape(18.dp)).padding(14.dp)
                ) {
                    Text(stringResource(R.string.task_info_plan), color = AiriTheme.onSurface, fontWeight = FontWeight.SemiBold)
                    taskInfo.currentAction.takeIf(String::isNotBlank)?.let { action ->
                        Text(action, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp))
                    }
                    if (taskInfo.totalSteps > 0) {
                        Text(stringResource(R.string.task_info_progress, taskInfo.completedSteps, taskInfo.totalSteps), color = AiriTheme.onSurface, fontSize = 13.sp, modifier = Modifier.padding(top = 5.dp))
                    }
                    taskInfo.subtasks.take(6).forEachIndexed { index, subtask ->
                        Text("${index + 1}. $subtask", color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.task_info_signal_title), color = AiriTheme.onSurface, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.task_info_signal_value), color = AiriTheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(12.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(0.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.height(156.dp),
            ) { items(cards) { MetricCard(it) } }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth().background(AiriTheme.surfaceVariant, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.History, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(stringResource(R.string.task_info_when), color = AiriTheme.onSurfaceVariant, fontSize = 11.sp)
                    Text(stringResource(R.string.task_info_when_value, formatDuration(elapsed)), color = AiriTheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Text("${metrics.satisfiedConditions}/4", color = SemanticError, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(14.dp))
            Divider(color = AiriTheme.outline.copy(alpha = 0.5f))
            Text(stringResource(R.string.task_info_conditions), color = AiriTheme.onSurface, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
            Text(stringResource(R.string.task_info_conditions_value), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            if (metrics.scopedEvents.any { it.severity == ActivitySeverity.ERROR }) {
                Text(stringResource(R.string.task_info_has_errors), color = SemanticError, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

private data class TaskMetric(val icon: ImageVector, val label: String, val value: Int)

@Composable
private fun MetricCard(metric: TaskMetric) {
    Row(Modifier.fillMaxWidth().background(AiriTheme.surfaceVariant, RoundedCornerShape(18.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(metric.icon, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Column(Modifier.padding(horizontal = 8.dp)) {
            Text(metric.value.toString(), color = AiriTheme.onSurface, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(metric.label, color = AiriTheme.onSurfaceVariant, fontSize = 11.sp)
        }
    }
}

private fun formatDuration(ms: Long): String {
    val seconds = TimeUnit.MILLISECONDS.toSeconds(ms)
    return if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"
}
