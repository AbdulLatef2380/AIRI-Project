package com.airi.assistant.ui.activity

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.agent.durable.ApprovalContinuationStatus
import com.airi.assistant.agent.durable.DurableOperationStatus
import com.airi.assistant.agent.durable.DurableTask
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.durable.ExternalOperationStatus
import com.airi.assistant.agent.durable.TaskControlCommand
import com.airi.assistant.agent.durable.TaskPauseReason
import com.airi.assistant.agent.durable.TaskQueueWaitReason
import com.airi.assistant.agent.durable.TaskStepStatus
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.ui.theme.SemanticError
import com.airi.assistant.ui.theme.SemanticSuccess
import com.airi.assistant.ui.theme.SemanticWarn
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Durable task projection for the task execution center; never renders raw checkpoints or event details. */
@Composable
fun TaskTrackingCard(
    task: DurableTask,
    onCommand: (TaskControlCommand) -> Unit,
    onPriorityChange: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var confirmCancel by remember(task.id, task.stateVersion) { mutableStateOf(false) }
    val sensitiveHidden = stringResource(R.string.task_tracking_sensitive_hidden)
    val currentStep = task.plan.firstOrNull { it.id == task.currentStepId }
        ?: task.plan.firstOrNull { it.status == TaskStepStatus.RUNNING || it.status == TaskStepStatus.PAUSED }
    val nextStep = task.plan.firstOrNull { it.status == TaskStepStatus.PENDING }
    val importantTools = remember(task.plan, currentStep?.id) {
        task.plan.mapNotNull { it.toolSummary.takeIf(String::isNotBlank) }
            .distinct()
            .take(3)
            .map { safeTaskText(it.replace(Regex("\\s*,\\s*"), " · "), sensitiveHidden) }
    }
    val currentRunId = task.currentRunId ?: task.runs.lastOrNull()?.id
    val updatedAt = remember(task.updatedAtMs) {
        // Avoid Android DateFormat.is24HourFormat(), which can receive a null
        // framework Context during Compose instrumentation rendering.
        SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(task.updatedAtMs))
    }
    val waitingReason = when {
        task.queueWaitReason == TaskQueueWaitReason.CONCURRENCY_LIMIT -> stringResource(R.string.task_tracking_wait_concurrency)
        task.queueWaitReason == TaskQueueWaitReason.PROJECT_RESOURCE_LOCK -> stringResource(R.string.task_tracking_wait_project_lock)
        task.queueWaitReason == TaskQueueWaitReason.FEATURE_ROLLOUT_DISABLED -> stringResource(R.string.task_tracking_wait_rollout)
        task.queueWaitReason == TaskQueueWaitReason.HIGHER_PRIORITY_TASK -> stringResource(R.string.task_tracking_wait_priority)
        task.pauseReason == TaskPauseReason.APPROVAL || task.approvalContinuations.any {
            it.status == ApprovalContinuationStatus.PENDING
        } -> stringResource(R.string.task_tracking_wait_approval)
        task.pauseReason == TaskPauseReason.NETWORK -> stringResource(R.string.task_tracking_wait_network)
        task.pauseReason == TaskPauseReason.WORKER_INTERRUPTED || task.pauseReason == TaskPauseReason.SYSTEM ->
            stringResource(R.string.task_tracking_wait_recovery)
        task.pauseReason == TaskPauseReason.PROVIDER -> stringResource(R.string.task_tracking_wait_provider)
        task.budgetPauseReason != null -> stringResource(
            R.string.task_tracking_wait_budget,
            task.budgetPauseReason.name.lowercase().replace('_', ' '),
        )
        task.status == DurableTaskStatus.WAITING_EXTERNAL -> {
            val operation = task.externalOperations.firstOrNull { !it.externalStatus.isTerminal }
            stringResource(
                R.string.task_tracking_wait_external,
                operation?.externalProvider?.let { safeTaskText(it, sensitiveHidden) }
                    ?: operation?.externalStatus?.name?.lowercase()
                    ?: "external operation",
            )
        }
        task.status == DurableTaskStatus.WAITING_TIMER -> stringResource(R.string.task_tracking_wait_timer)
        task.status == DurableTaskStatus.PAUSED -> stringResource(R.string.task_tracking_wait_paused)
        else -> stringResource(R.string.task_tracking_wait_none)
    }
    val statusColor = when (task.status) {
        DurableTaskStatus.RUNNING -> CosmicAccent
        DurableTaskStatus.COMPLETED -> SemanticSuccess
        DurableTaskStatus.FAILED, DurableTaskStatus.CANCELLED -> SemanticError
        DurableTaskStatus.PAUSED, DurableTaskStatus.PAUSED_PROVIDER, DurableTaskStatus.PAUSED_BUDGET -> SemanticWarn
        else -> AiriTheme.onSurfaceVariant
    }
    val canPause = task.status == DurableTaskStatus.RUNNING
    val canResume = task.status in setOf(DurableTaskStatus.PAUSED, DurableTaskStatus.READY_FOR_CONTINUATION) &&
        task.pauseReason != TaskPauseReason.APPROVAL &&
        task.approvalContinuations.none {
            it.status == ApprovalContinuationStatus.PENDING || it.status == ApprovalContinuationStatus.CLAIMED
        } &&
        task.operations.none { it.status == DurableOperationStatus.CLAIMED || it.status == DurableOperationStatus.UNKNOWN } &&
        task.externalOperations.none { it.externalStatus == ExternalOperationStatus.UNKNOWN }
    val canCancel = !task.isTerminal

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = AiriTheme.surface,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.28f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Timeline, contentDescription = null, tint = statusColor, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        safeTaskText(task.title, sensitiveHidden),
                        color = AiriTheme.onBackground,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        task.status.name.lowercase().replace('_', ' '),
                        color = statusColor,
                        fontSize = 11.sp,
                        modifier = Modifier.testTag("task-status"),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.task_tracking_priority, task.priority),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f).testTag("task-priority"),
                    )
                    if (task.status == DurableTaskStatus.QUEUED) {
                        TextButton(onClick = { onPriorityChange(task.priority - 1) }) {
                            Text(stringResource(R.string.task_tracking_priority_lower), fontSize = 10.sp)
                        }
                        TextButton(onClick = { onPriorityChange(task.priority + 1) }) {
                            Text(stringResource(R.string.task_tracking_priority_raise), fontSize = 10.sp)
                        }
                    }
                }
                InfoLine(
                    label = stringResource(R.string.task_tracking_objective),
                    value = safeTaskText(task.description.ifBlank { task.title }, sensitiveHidden),
                    tag = "task-objective",
                )
                InfoLine(
                    label = stringResource(R.string.task_tracking_current_run),
                    value = currentRunId ?: stringResource(R.string.task_tracking_not_started),
                    tag = "task-current-run",
                )
                InfoLine(
                    label = stringResource(R.string.task_tracking_current_step),
                    value = currentStep?.let { safeTaskText(it.title, sensitiveHidden) }
                        ?: stringResource(R.string.task_tracking_no_current_step),
                    tag = "task-current-step",
                )
                InfoLine(
                    label = stringResource(R.string.task_tracking_next_step),
                    value = nextStep?.let { safeTaskText(it.title, sensitiveHidden) }
                        ?: stringResource(R.string.task_tracking_no_next_step),
                    tag = "task-next-step",
                )
                InfoLine(
                    label = stringResource(R.string.task_tracking_tools),
                    value = importantTools.takeIf { it.isNotEmpty() }?.joinToString(" · ")
                        ?: stringResource(R.string.task_tracking_no_tools),
                    tag = "task-important-tools",
                )
                InfoLine(
                    label = stringResource(R.string.task_tracking_waiting_reason),
                    value = waitingReason,
                    tag = "task-waiting-reason",
                )
                InfoLine(
                    label = stringResource(R.string.task_tracking_last_updated),
                    value = updatedAt,
                    tag = "task-last-updated",
                )
                if (task.progressPercent in 0..100) {
                    LinearProgressIndicator(
                        progress = { task.progressPercent / 100f },
                        modifier = Modifier.fillMaxWidth().testTag("task-progress"),
                        color = statusColor,
                        trackColor = AiriTheme.onSurface.copy(alpha = 0.08f),
                    )
                }
                val recentEvents = task.timeline.takeLast(3)
                if (recentEvents.isNotEmpty()) {
                    Text(
                        stringResource(R.string.task_tracking_recent_events),
                        color = CosmicAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    recentEvents.forEach { event ->
                        Text(
                            text = safeTaskText(event.summary, sensitiveHidden),
                            color = AiriTheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (canPause) {
                    OutlinedButton(
                        modifier = Modifier.testTag("task-control-pause"),
                        onClick = { onCommand(TaskControlCommand.Pause(task.id, task.stateVersion)) },
                    ) {
                        Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.task_tracking_pause))
                    }
                }
                if (canResume) {
                    Button(
                        modifier = Modifier.testTag("task-control-resume"),
                        onClick = { onCommand(TaskControlCommand.Resume(task.id, task.stateVersion)) },
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.task_tracking_resume))
                    }
                }
                if (canCancel) {
                    TextButton(
                        modifier = Modifier.testTag("task-control-cancel"),
                        onClick = { confirmCancel = true },
                    ) {
                        Icon(Icons.Outlined.Cancel, contentDescription = null, tint = SemanticError, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.task_tracking_cancel), color = SemanticError)
                    }
                }
            }
        }
    }

    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text(stringResource(R.string.task_tracking_cancel_title)) },
            text = { Text(stringResource(R.string.task_tracking_cancel_message, safeTaskText(task.title, sensitiveHidden))) },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("task-control-cancel-confirm"),
                    onClick = {
                        confirmCancel = false
                        onCommand(TaskControlCommand.Cancel(task.id, task.stateVersion))
                    },
                ) { Text(stringResource(R.string.task_tracking_cancel_confirm), color = SemanticError) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String, tag: String) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, color = AiriTheme.onSurfaceVariant, fontSize = 10.sp, fontWeight = FontWeight.Medium)
        Text(
            value,
            color = AiriTheme.onBackground,
            fontSize = 12.sp,
            modifier = Modifier.testTag(tag),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val SENSITIVE_TASK_TEXT = Regex(
    "(?i)(api[_ -]?key|password|secret|authorization|bearer\\s+[a-z0-9._-]+|token\\s*[:=])"
)

private fun safeTaskText(value: String, redactedLabel: String): String {
    val normalized = value.replace(Regex("\\s+"), " ").trim()
    if (SENSITIVE_TASK_TEXT.containsMatchIn(normalized)) return redactedLabel
    return normalized.take(240)
}
