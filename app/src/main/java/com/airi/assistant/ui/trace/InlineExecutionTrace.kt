package com.airi.assistant.ui.trace

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R
import com.airi.assistant.core.AgentEventBus
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.execution.AttachmentDeliveryEvidence
import com.airi.assistant.ui.activity.ActivityEvent
import com.airi.assistant.ui.activity.AgentLifecycleTrackerPanel
import com.airi.assistant.ui.components.AiriGenerationCanvas
import com.airi.assistant.ui.components.AiriGenerationKind
import com.airi.assistant.ui.components.UnifiedAttachmentItemCollection
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.ui.components.toAttachmentPresentationItem

/** Renders one execution-owned, grouped timeline inline with the assistant turn. */
@Composable
fun InlineExecutionTrace(
    executionId: String,
    entries: List<ExecutionTraceEvent>,
    isWorking: Boolean,
    activityEvents: List<ActivityEvent> = emptyList(),
    attachmentEvidence: List<AttachmentDeliveryEvidence> = emptyList(),
    modifier: Modifier = Modifier,
) {
    if (executionId.isBlank()) return

    val projection = rememberExecutionProjection(executionId, entries, activityEvents)
    // Never render an empty or admission-only panel for a direct response.
    // Once a user-visible activity is admitted, the same surface remains
    // visible through its terminal milestone.
    if ((!projection.admitted || projection.events.isEmpty()) && attachmentEvidence.isEmpty()) return

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (projection.admitted && projection.events.isNotEmpty()) {
            AgentLifecycleTrackerPanel(
                projection = projection,
                isWorking = isWorking,
                modifier = Modifier,
            )
        }
        if (isWorking) {
            runningGeneration(entries)?.let { AiriGenerationCanvas(it) }
        }
        if (attachmentEvidence.isNotEmpty()) {
            UnifiedAttachmentItemCollection(
                items = remember(attachmentEvidence) { attachmentEvidence.toTracePresentationItems() },
                compact = true,
                context = com.airi.assistant.ui.components.AttachmentPresentationContext.TRACE,
            )
        }
    }
}

/**
 * Maps delivery evidence to presentation items outside composition.
 * Keeping the `List.map` call here (not inside a @Composable) avoids the
 * FlowOperatorInvokedInComposition lint error, which flags any `.map` call
 * within composition when `kotlinx.coroutines.flow.map` is imported.
 */
private fun List<AttachmentDeliveryEvidence>.toTracePresentationItems() =
    map { it.toAttachmentPresentationItem() }


/** The newest generation tool call that has not reached a terminal event. */
private fun runningGeneration(entries: List<ExecutionTraceEvent>): AiriGenerationKind? {
    val last = entries.lastOrNull { AiriGenerationKind.forTool(it.toolName) != null } ?: return null
    val finished = last.kind == ExecutionTraceKind.TOOL_COMPLETED ||
        last.kind == ExecutionTraceKind.TOOL_FAILED ||
        last.kind == ExecutionTraceKind.TOOL_UNKNOWN
    return if (finished) null else AiriGenerationKind.forTool(last.toolName)
}

@Composable
fun rememberExecutionProjection(
    executionId: String,
    entries: List<ExecutionTraceEvent>,
    activityEvents: List<ActivityEvent>,
): UnifiedExecutionTraceProjection {
    val context = LocalContext.current
    val planningTaskLabel = stringResource(R.string.agent_trace_live_planning_task)
    val executionCompletedLabel = stringResource(R.string.agent_trace_kind_completed)
    // Only this execution's events: another run's activity must not recompose every bubble.
    // Flow operators must not run during composition (lint FlowOperatorInvokedInComposition);
    // StateFlow.value must not be read in composition either
    // (lint StateFlowValueCalledInComposition): start empty and let the
    // collection below populate the state immediately from the StateFlow.
    val canonicalEvents by produceState(
        initialValue = emptyList(),
        executionId,
    ) {
        AgentEventBus.recent
            .map { events -> events.filter { it.executionId == executionId } }
            .distinctUntilChanged()
            .collect { value = it }
    }
    return remember(
        executionId,
        entries,
        activityEvents,
        canonicalEvents,
        planningTaskLabel,
        executionCompletedLabel,
    ) {
        UnifiedExecutionTraceProjector.projectReconciled(
            executionId = executionId,
            canonicalEvents = canonicalEvents,
            compatibilityEntries = entries,
            // ChatViewModel hydrates entries from ExecutionTraceArchive for historical messages.
            archivedEntries = emptyList(),
            activityEvents = activityEvents,
            planningTaskLabel = planningTaskLabel,
            executionCompletedLabel = executionCompletedLabel,
            titleResolver = { machineTag, fallback ->
                localizedTraceTitle(context, machineTag, fallback)
            },
        )
    }
}

/**
 * True when [InlineExecutionTrace] would render a panel for these events. Lets other screens
 * (the agent-log detail) decide whether to show the unified timeline or fall back to raw steps.
 * Admission depends only on event categories, so the labels are irrelevant here.
 */
fun executionTraceAdmitted(
    executionId: String,
    entries: List<ExecutionTraceEvent>,
    activityEvents: List<ActivityEvent> = emptyList(),
): Boolean = UnifiedExecutionTraceProjector.projectProjection(
    executionId = executionId,
    traceEntries = entries,
    activityEvents = activityEvents,
    planningTaskLabel = "",
    executionCompletedLabel = "",
).let { it.admitted && it.events.isNotEmpty() }

private val TRACE_TAG_PATTERN = Regex("[a-z0-9_]+")

private fun localizedTraceTitle(context: Context, machineTag: String?, fallback: String): String {
    val tag = machineTag?.substringBefore(':')?.trim()?.lowercase()?.takeIf { it.matches(TRACE_TAG_PATTERN) }
        ?: return fallback
    val resourceId = context.resources.getIdentifier(
        "agent_trace_title_$tag",
        "string",
        context.packageName,
    )
    return resourceId.takeIf { it != 0 }?.let { id -> context.getString(id) } ?: fallback
}
