package com.airi.assistant.ui.activity

import android.text.format.DateUtils
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.trace.isGenerativeUiTag
import com.airi.assistant.ui.trace.traceCardSurface
import com.airi.assistant.ui.trace.traceFailureColor
import com.airi.assistant.ui.trace.traceRunningColor
import com.airi.assistant.ui.trace.traceSuccessColor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.airi.assistant.R
import com.airi.assistant.ui.trace.UnifiedExecutionTraceGroup
import com.airi.assistant.ui.trace.UnifiedExecutionTraceEvent
import com.airi.assistant.ui.trace.UnifiedExecutionTraceProjection
import com.airi.assistant.ui.trace.UnifiedExecutionTraceTaskNode
import com.airi.assistant.ui.trace.UnifiedTraceCategory
import com.airi.assistant.execution.privacy.PrivacyGuard

/** Compact, borderless activity surface embedded in the assistant turn. */
@Composable
fun AgentLifecycleTrackerPanel(
    projection: UnifiedExecutionTraceProjection,
    isWorking: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    // Keep the live surface compact by default. Details are user-invoked so the
    // execution trace supports the answer instead of competing with it.
    var expanded by rememberSaveable { mutableStateOf(false) }
    val executionId = projection.events.firstOrNull()?.executionId.orEmpty()
    var expandedGroups by rememberSaveable(executionId) { mutableStateOf<List<String>>(emptyList()) }
    var expandedEvents by rememberSaveable(executionId) { mutableStateOf<List<String>>(emptyList()) }
    val panelDescription = stringResource(R.string.agent_trace_panel_description)
    val lastEventKey = projection.events.lastOrNull()?.let { it.eventId to it.status }
    val latestStatus = projection.lastActivity?.status ?: projection.events.lastOrNull()?.status
    val isWaiting = latestStatus == TaskStatus.WAITING
    val isTerminal = latestStatus == TaskStatus.COMPLETED || latestStatus == TaskStatus.FAILED || latestStatus == TaskStatus.CANCELLED

    LaunchedEffect(lastEventKey, expanded, projection.executionRoot != null, projection.taskTree.size) {
        if (expanded && (projection.groups.isNotEmpty() || projection.executionRoot != null || projection.taskTree.isNotEmpty()) &&
            listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 >= listState.layoutInfo.totalItemsCount - 2) {
            listState.animateScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
        }
    }

    if (projection.events.isEmpty() && !isWorking) return
    // Same surface and corner family as the Generative UI card, with a quiet status outline:
    // failures and live work are visible at a glance, finished runs stay borderless.
    val failureColor = traceFailureColor()
    val runningColor = traceRunningColor()
    val outlineColor = when {
        latestStatus == TaskStatus.FAILED -> failureColor.copy(alpha = 0.38f)
        isWorking && !isTerminal && !isWaiting -> runningColor.copy(alpha = 0.28f)
        else -> null
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(traceCardSurface().copy(alpha = 0.55f), AIRIShapes.md)
            .then(if (outlineColor != null) Modifier.border(1.dp, outlineColor, AIRIShapes.md) else Modifier)
            .semantics {
                contentDescription = panelDescription
            },
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        ActivitySummaryRow(
            summary = projection,
            expanded = expanded,
            onToggle = { expanded = !expanded },
            isWorking = isWorking,
            isWaiting = isWaiting,
            isTerminal = isTerminal,
        )
        AnimatedVisibility(visible = expanded) {
            if (projection.executionRoot != null) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("agent-trace-list")
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    traceNodeItems(
                        node = projection.executionRoot,
                        depth = 0,
                        expandedEvents = expandedEvents,
                        onToggleEvent = { event ->
                            val canExpand = !event.detailLog.isNullOrBlank() ||
                                event.inputParams.isNotEmpty() || event.outputSummary != null ||
                                event.provenance != null || event.durationMs != null || event.errorCode != null
                            if (canExpand) {
                                expandedEvents = if (event.eventId in expandedEvents) {
                                    expandedEvents - event.eventId
                                } else {
                                    expandedEvents + event.eventId
                                }
                            }
                        },
                    )
                }
            } else if (projection.groups.isNotEmpty()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("agent-trace-list")
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    projection.groups.forEach { group ->
                        item(key = "group-${group.id}") {
                            ActivityGroupHeader(
                                group = group,
                                expanded = group.id in expandedGroups,
                                onToggle = {
                                    expandedGroups = if (group.id in expandedGroups) {
                                        expandedGroups - group.id
                                    } else {
                                        expandedGroups + group.id
                                    }
                                },
                            )
                        }
                        if (group.id in expandedGroups) {
                            items(group.events, key = { "event-${it.eventId}" }) { event ->
                                ActivityEventRow(
                                    event = event,
                                    depth = 0,
                                    expanded = event.eventId in expandedEvents,
                                    onToggle = {
                                        if (!event.detailLog.isNullOrBlank() || event.outputSummary != null || event.provenance != null ||
                                            event.inputParams.isNotEmpty() || event.durationMs != null || event.errorCode != null) {
                                            expandedEvents = if (event.eventId in expandedEvents) {
                                                expandedEvents - event.eventId
                                            } else {
                                                expandedEvents + event.eventId
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            } else if (projection.taskTree.isNotEmpty()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("agent-trace-list")
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    projection.taskTree.forEach { node ->
                        traceNodeItems(
                            node = node,
                            depth = 0,
                            expandedEvents = expandedEvents,
                            onToggleEvent = { event ->
                                val canExpand = !event.detailLog.isNullOrBlank() ||
                                    event.inputParams.isNotEmpty() || event.outputSummary != null ||
                                    event.provenance != null || event.durationMs != null ||
                                    event.errorCode != null
                                if (canExpand) {
                                    expandedEvents = if (event.eventId in expandedEvents) {
                                        expandedEvents - event.eventId
                                    } else {
                                        expandedEvents + event.eventId
                                    }
                                }
                            },
                        )
                    }
                }
            } else if (isWorking) {
                Text(
                    text = stringResource(R.string.agent_lifecycle_working),
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private fun LazyListScope.traceNodeItems(
    node: UnifiedExecutionTraceTaskNode,
    depth: Int,
    expandedEvents: List<String>,
    onToggleEvent: (UnifiedExecutionTraceEvent) -> Unit,
) {
    item(key = "tree-event-${node.event.eventId}") {
        ActivityEventRow(
            event = node.event,
            depth = depth,
            expanded = node.event.eventId in expandedEvents,
            onToggle = { onToggleEvent(node.event) },
        )
    }
    node.children.forEach { child ->
        traceNodeItems(child, depth + 1, expandedEvents, onToggleEvent)
    }
}

@Composable
private fun ActivitySummaryRow(
    summary: UnifiedExecutionTraceProjection,
    expanded: Boolean,
    onToggle: () -> Unit,
    isWorking: Boolean,
    isWaiting: Boolean,
    isTerminal: Boolean,
) {
    val latestStatus = summary.lastActivity?.status ?: summary.events.lastOrNull()?.status
    val items = buildList {
        summary.summary.filesRead.takeIf { it > 0 }?.let {
            add(stringResource(if (isTerminal) R.string.agent_trace_summary_files_completed else R.string.agent_trace_summary_files, it))
        }
        summary.summary.filesEdited.takeIf { it > 0 }?.let {
            add(stringResource(if (isTerminal) R.string.agent_trace_summary_files_edited_completed else R.string.agent_trace_summary_files_edited, it))
        }
        summary.summary.commandsExecuted.takeIf { it > 0 }?.let { add(stringResource(R.string.agent_trace_summary_commands, it)) }
        summary.summary.toolsUsed.takeIf { it > 0 }?.let { add(stringResource(R.string.agent_trace_summary_tools, it)) }
        summary.summary.searches.takeIf { it > 0 }?.let { add(stringResource(R.string.agent_trace_summary_searches, it)) }
        summary.summary.memoryOperations.takeIf { it > 0 }?.let { add(stringResource(R.string.agent_trace_summary_memory, it)) }
        summary.summary.tasks.takeIf { it > 0 }?.let { add(stringResource(R.string.agent_trace_summary_tasks, it)) }
    }
    val lastActivity = summary.lastActivity ?: summary.events.lastOrNull()
    val progressMessage = when {
        !summary.admitted -> null
        isWaiting -> R.string.agent_lifecycle_waiting_approval
        lastActivity != null && lastActivity.machineTag == "execution_completed" &&
            lastActivity.status == TaskStatus.COMPLETED -> R.string.agent_lifecycle_response_ready
        lastActivity != null && lastActivity.category == UnifiedTraceCategory.FILE &&
            lastActivity.status == TaskStatus.RUNNING -> R.string.agent_lifecycle_reading_attachments
        lastActivity != null && lastActivity.category == UnifiedTraceCategory.FILE &&
            lastActivity.status == TaskStatus.COMPLETED -> R.string.agent_lifecycle_files_read
        lastActivity != null &&
            (lastActivity.category == UnifiedTraceCategory.TOOL || lastActivity.category == UnifiedTraceCategory.CONNECTOR) &&
            lastActivity.status == TaskStatus.FAILED -> R.string.agent_lifecycle_tool_failed
        isWorking -> R.string.agent_lifecycle_understood
        else -> null
    }
    val activeNode = summary.currentStep ?: summary.lastActivity
    val executionCounts = stringResource(
        R.string.agent_trace_execution_counts,
        summary.summary.tasks,
        summary.summary.toolsUsed,
    )
    val toggleDescription = stringResource(
        if (expanded) R.string.agent_trace_collapse_panel else R.string.agent_trace_expand_panel,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent-trace-summary")
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics {
                contentDescription = toggleDescription
            }
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = when {
                isWaiting -> Icons.Outlined.HourglassEmpty
                latestStatus == TaskStatus.FAILED -> Icons.Outlined.ErrorOutline
                latestStatus == TaskStatus.CANCELLED -> Icons.Outlined.ErrorOutline
                isWorking && !isTerminal -> Icons.Outlined.Build
                isTerminal -> Icons.Outlined.TaskAlt
                else -> Icons.Outlined.TaskAlt
            },
            contentDescription = null,
            tint = when {
                isWaiting -> AiriTheme.colorScheme.tertiary
                latestStatus == TaskStatus.FAILED -> AiriTheme.colorScheme.error
                latestStatus == TaskStatus.CANCELLED -> AiriTheme.colorScheme.outline
                isWorking && !isTerminal -> AiriTheme.colorScheme.primary
                else -> AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
            },
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            if (isWaiting) {
                Text(
                    text = stringResource(R.string.agent_lifecycle_status_waiting),
                    color = AiriTheme.colorScheme.tertiary,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                )
            } else if (latestStatus == TaskStatus.FAILED || latestStatus == TaskStatus.CANCELLED) {
                Text(
                    text = stringResource(
                        if (latestStatus == TaskStatus.FAILED) {
                            R.string.agent_lifecycle_status_failed
                        } else {
                            R.string.agent_lifecycle_status_cancelled
                        },
                    ),
                    color = if (latestStatus == TaskStatus.FAILED) {
                        AiriTheme.colorScheme.error
                    } else {
                        AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (items.isEmpty() && !isWaiting && latestStatus != TaskStatus.FAILED && latestStatus != TaskStatus.CANCELLED) {
                Text(
                    text = stringResource(R.string.agent_lifecycle_working),
                    color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (items.isNotEmpty()) {
                Text(
                    text = items.joinToString(" · "),
                    color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            progressMessage?.let { messageRes ->
                Text(
                    text = if (messageRes == R.string.agent_lifecycle_files_read) {
                        stringResource(messageRes, summary.summary.filesRead)
                    } else {
                        stringResource(messageRes)
                    },
                    color = AiriTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.testTag("agent-trace-human-progress"),
                )
            }
            activeNode?.let { node ->
                Text(
                    text = stringResource(R.string.agent_trace_active_node, node.title),
                    color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("agent-trace-active-node"),
                )
            }
            if (summary.summary.tasks > 0 || summary.summary.toolsUsed > 0) {
                Text(
                    text = executionCounts,
                    color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.testTag("agent-trace-execution-counts"),
                )
            }
        }
        Icon(
            imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = null,
            tint = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun ActivityGroupHeader(group: UnifiedExecutionTraceGroup, expanded: Boolean, onToggle: () -> Unit) {
    val title = when (group.category) {
        UnifiedTraceCategory.MODEL -> stringResource(R.string.agent_trace_group_model)
        UnifiedTraceCategory.FILE -> stringResource(R.string.agent_trace_group_files)
        UnifiedTraceCategory.COMMAND -> stringResource(R.string.agent_trace_group_commands)
        UnifiedTraceCategory.TOOL, UnifiedTraceCategory.CONNECTOR -> stringResource(R.string.agent_trace_group_tools)
        UnifiedTraceCategory.SEARCH -> stringResource(R.string.agent_trace_group_search)
        UnifiedTraceCategory.MEMORY -> stringResource(R.string.agent_trace_group_memory)
        UnifiedTraceCategory.PLAN, UnifiedTraceCategory.TASK -> stringResource(R.string.agent_trace_group_tasks)
        UnifiedTraceCategory.SYSTEM -> stringResource(R.string.agent_trace_group_activity)
    }
    val groupLabel = stringResource(R.string.agent_trace_group_count, title, group.events.size)
    val toggleDescription = stringResource(
        if (expanded) R.string.agent_trace_collapse_group else R.string.agent_trace_expand_group,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics {
                contentDescription = "$groupLabel. $toggleDescription"
            }
            .padding(start = 26.dp, end = 6.dp, top = 5.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActivityCategoryIcon(group.category, Modifier.size(15.dp))
        Spacer(Modifier.width(7.dp))
        Text(
            text = groupLabel,
            modifier = Modifier.weight(1f),
            color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
        )
        Icon(
            imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = null,
            tint = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
private fun ActivityEventRow(
    event: com.airi.assistant.ui.trace.UnifiedExecutionTraceEvent,
    depth: Int = 0,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val context = LocalContext.current
    val canExpand = !event.detailLog.isNullOrBlank() || event.inputParams.isNotEmpty() ||
        event.outputSummary != null || event.provenance != null || event.durationMs != null || event.errorCode != null
    val accessibleStatus = statusLabel(event.status)
    val generativeUi = isGenerativeUiTag(event.machineTag)
    val displayTitle = safeTraceText(event.title, 120)
    // Generative UI rows already carry a human title; the technical-name layout is for raw tools.
    val technicalEvent = !generativeUi && (event.category == UnifiedTraceCategory.TOOL ||
        event.category == UnifiedTraceCategory.CONNECTOR)
    val humanTitle = stringResource(
        if (event.category == UnifiedTraceCategory.CONNECTOR) {
            R.string.agent_trace_event_connection_action
        } else {
            R.string.agent_trace_event_tool_action
        },
    )
    val detailToggleDescription = stringResource(
        if (expanded) R.string.agent_trace_collapse_event else R.string.agent_trace_expand_event,
    )
    val detailDescription = buildList {
        if (event.inputParams.isNotEmpty()) add("${event.inputParams.size} input parameters")
        event.durationMs?.let { add("${it.coerceIn(0L, MAX_TRACE_DURATION_MS)} ms") }
        if (event.errorCode != null) add("execution outcome recorded")
    }.joinToString(". ")
    val color = when (event.status) {
        TaskStatus.RUNNING -> AiriTheme.colorScheme.onSurface
        TaskStatus.FAILED -> AiriTheme.colorScheme.error
        TaskStatus.WAITING, TaskStatus.PENDING, TaskStatus.COMPLETED, TaskStatus.CANCELLED -> AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f)
    }
    val accessibleEventDescription = buildList {
        if (technicalEvent) add(humanTitle)
        add(displayTitle)
        add(accessibleStatus)
        detailDescription.takeIf(String::isNotBlank)?.let(::add)
        add(detailToggleDescription)
    }.joinToString(". ")
    Column(Modifier.fillMaxWidth().testTag("agent-trace-event-${event.eventId}")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (canExpand) Modifier.clickable(role = Role.Button, onClick = onToggle) else Modifier)
                .then(if (canExpand) Modifier.semantics(mergeDescendants = true) {
                    contentDescription = accessibleEventDescription
                } else Modifier.semantics(mergeDescendants = true) {
                    contentDescription = if (technicalEvent) {
                        "$humanTitle. $displayTitle. $accessibleStatus"
                    } else {
                        "$displayTitle. $accessibleStatus"
                    }
                })
                .padding(start = (48 + depth * 18).dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActivityCategoryIcon(event.category, Modifier.size(15.dp), generativeUi = generativeUi)
            Spacer(Modifier.width(7.dp))
            if (technicalEvent) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = humanTitle,
                        color = color,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (event.status == TaskStatus.RUNNING || event.status == TaskStatus.FAILED) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.agent_trace_event_technical_name),
                        color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                    Text(
                        text = displayTitle,
                        modifier = Modifier.testTag("agent-trace-technical-token"),
                        color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            textDirection = TextDirection.Ltr,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    text = displayTitle,
                    modifier = Modifier.weight(1f),
                    color = color,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (event.status == TaskStatus.RUNNING || event.status == TaskStatus.FAILED) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            event.durationMs?.takeIf { it >= 0L }?.let { durationMs ->
                Text(
                    text = stringResource(R.string.agent_trace_event_completed_in, formatTraceDuration(durationMs)),
                    color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
            event.timestampMs.takeIf { it > 0L }?.let { timestampMs ->
                Text(
                    text = DateUtils.formatDateTime(context, timestampMs, DateUtils.FORMAT_SHOW_TIME),
                    color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
            StatusIcon(event.status)
            if (canExpand) {
                Spacer(Modifier.width(3.dp))
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        AnimatedVisibility(visible = expanded && canExpand) {
            Column(
                modifier = Modifier.padding(start = (70 + depth * 18).dp, end = 10.dp, bottom = 5.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                if (!event.detailLog.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.agent_trace_event_details),
                        color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(
                        text = safeTraceText(event.detailLog.orEmpty()),
                        color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelSmall.copy(
                            textDirection = if (technicalEvent) TextDirection.Ltr else TextDirection.Content,
                        ),
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (event.inputParams.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.agent_trace_event_inputs),
                        color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    event.inputParams.entries.take(8).forEach { (key, value) ->
                        Text(
                            text = "$key: ${PrivacyGuard.redactTraceField(key, value)}",
                            color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                event.durationMs?.let { durationMs ->
                    Text(
                        text = stringResource(
                            R.string.agent_trace_event_duration,
                            durationMs.coerceIn(0L, MAX_TRACE_DURATION_MS),
                        ),
                        color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                event.outputSummary?.let { output ->
                    Text(
                        text = stringResource(R.string.agent_trace_event_output, safeTraceText(output)),
                        color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                event.provenance?.let { source ->
                    Text(
                        text = stringResource(R.string.agent_trace_event_source, safeTraceText(source, 80)),
                        color = AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                event.errorCode?.let {
                    Text(
                        text = stringResource(R.string.agent_trace_event_reason, "execution outcome recorded"),
                        color = if (event.status == TaskStatus.FAILED) AiriTheme.colorScheme.error else AiriTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

private const val MAX_TRACE_DURATION_MS = 24L * 60L * 60L * 1_000L

private fun safeTraceText(value: String, maximumChars: Int = 240): String {
    val normalized = value.trim()
    if (normalized.isBlank()) return ""
    if (Regex("(?is)(tell\\s+the\\s+user|do\\s+not\\s+quote|permission_denied|stack\\s*trace|provider\\s+response)").containsMatchIn(normalized)) {
        return "Execution details unavailable"
    }
    return PrivacyGuard.redactForTrace(normalized, maximumChars)
}

private fun formatTraceDuration(durationMs: Long): String = when {
    durationMs.coerceIn(0L, MAX_TRACE_DURATION_MS) < 1_000L -> "${durationMs.coerceIn(0L, MAX_TRACE_DURATION_MS)}ms"
    durationMs.coerceIn(0L, MAX_TRACE_DURATION_MS) < 60_000L -> "${durationMs.coerceIn(0L, MAX_TRACE_DURATION_MS) / 1_000L}s"
    else -> "${durationMs.coerceIn(0L, MAX_TRACE_DURATION_MS) / 60_000L}m ${(durationMs.coerceIn(0L, MAX_TRACE_DURATION_MS) % 60_000L) / 1_000L}s"
}

@Composable
private fun ActivityCategoryIcon(category: UnifiedTraceCategory, modifier: Modifier, generativeUi: Boolean = false) {
    val icon = if (generativeUi) Icons.Outlined.AutoAwesome else when (category) {
        UnifiedTraceCategory.MODEL -> Icons.Outlined.Memory
        UnifiedTraceCategory.FILE -> Icons.Outlined.Description
        UnifiedTraceCategory.COMMAND -> Icons.Outlined.Terminal
        UnifiedTraceCategory.TOOL -> Icons.Outlined.Build
        UnifiedTraceCategory.SEARCH -> Icons.Outlined.Search
        UnifiedTraceCategory.MEMORY -> Icons.Outlined.Memory
        UnifiedTraceCategory.CONNECTOR -> Icons.Outlined.Language
        UnifiedTraceCategory.PLAN, UnifiedTraceCategory.TASK -> Icons.Outlined.Folder
        UnifiedTraceCategory.SYSTEM -> Icons.Outlined.TaskAlt
    }
    Icon(
        icon,
        contentDescription = null,
        tint = if (generativeUi) AiriTheme.colorScheme.primary.copy(alpha = 0.85f) else AiriTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
        modifier = modifier,
    )
}

@Composable
private fun StatusIcon(status: TaskStatus) {
    when (status) {
        TaskStatus.PENDING -> Icon(Icons.Outlined.RadioButtonUnchecked, stringResource(R.string.agent_lifecycle_status_pending), tint = AiriTheme.colorScheme.outline.copy(alpha = 0.55f), modifier = Modifier.size(14.dp))
        TaskStatus.WAITING -> Icon(Icons.Outlined.RadioButtonUnchecked, stringResource(R.string.agent_lifecycle_status_waiting), tint = AiriTheme.colorScheme.primary.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
        TaskStatus.RUNNING -> CircularProgressIndicator(Modifier.size(14.dp), color = AiriTheme.colorScheme.primary, strokeWidth = 2.dp)
        TaskStatus.COMPLETED -> Icon(Icons.Outlined.Check, stringResource(R.string.agent_lifecycle_status_completed), tint = traceSuccessColor().copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
        TaskStatus.FAILED -> Icon(Icons.Outlined.ErrorOutline, stringResource(R.string.agent_lifecycle_status_failed), tint = AiriTheme.colorScheme.error, modifier = Modifier.size(15.dp))
        TaskStatus.CANCELLED -> Icon(Icons.Outlined.ErrorOutline, stringResource(R.string.agent_lifecycle_status_cancelled), tint = AiriTheme.colorScheme.outline, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun statusLabel(status: TaskStatus): String = stringResource(
    when (status) {
        TaskStatus.PENDING -> R.string.agent_lifecycle_status_pending
        TaskStatus.WAITING -> R.string.agent_lifecycle_status_waiting
        TaskStatus.RUNNING -> R.string.agent_lifecycle_status_running
        TaskStatus.COMPLETED -> R.string.agent_lifecycle_status_completed
        TaskStatus.FAILED -> R.string.agent_lifecycle_status_failed
        TaskStatus.CANCELLED -> R.string.agent_lifecycle_status_cancelled
    },
)
