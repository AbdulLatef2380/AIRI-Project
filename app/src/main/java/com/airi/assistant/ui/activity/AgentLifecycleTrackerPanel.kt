package com.airi.assistant.ui.activity

import android.text.format.DateUtils
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.key
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.core.LiveStepDetail
import com.airi.assistant.core.LiveStepStore
import com.airi.assistant.core.subject
import com.airi.assistant.ui.computer.AiriComputerSheet
import com.airi.assistant.ui.computer.ComputerTab
import com.airi.assistant.core.ApprovalClock
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.trace.UnifiedExecutionTraceProjection
import com.airi.assistant.ui.trace.traceFailureColor
import com.airi.assistant.ui.trace.traceSuccessColor
import com.airi.assistant.ui.trace.traceWarningColor
import kotlinx.coroutines.delay

/**
 * The agent's work inside the assistant turn: how long it has worked, one line per real action,
 * and a live line saying what is happening now. Tapping an action opens the AIRI Computer sheet.
 */
@Composable
fun AgentLifecycleTrackerPanel(
    projection: UnifiedExecutionTraceProjection,
    isWorking: Boolean,
    modifier: Modifier = Modifier,
    /** In the chat the timeline is part of the reply; a docked host bounds it and it scrolls inside. */
    maxListHeight: Dp? = null,
) {
    if (projection.events.isEmpty() && !isWorking) return
    val timeline = remember(projection, isWorking) { buildActivityTimeline(projection, isWorking) }
    val executionId = projection.events.firstOrNull()?.executionId.orEmpty()
    // Open while the work is live, folded once done; an explicit tap wins over both.
    // Keyed on isWorking too: a tap made during the run must not keep the finished run open.
    var userChoice by rememberSaveable(executionId, isWorking) { mutableStateOf<Boolean?>(null) }
    val sharedHost = LocalComputerSheetHost.current
    val host = sharedHost ?: remember { ComputerSheetHost() }
    SideEffect { host.publish(executionId, timeline) }
    val canExpand = timeline.steps.isNotEmpty()
    val introducedFlow = remember(executionId, timeline.steps) {
        LiveStepStore.revision.map { introducedSteps(executionId, timeline.steps) }.distinctUntilChanged()
    }
    val initialIntroduced = remember(executionId, timeline.steps) { introducedSteps(executionId, timeline.steps) }
    val introduced by introducedFlow.collectAsStateWithLifecycle(initialValue = initialIntroduced)
    val groups = remember(timeline.steps, introduced) { groupSteps(timeline.steps, introduced) }
    // Every group is folded until tapped, so the reply reads as the agent's words with its work tucked in.
    var opened by rememberSaveable(executionId) { mutableStateOf(emptyList<String>()) }
    var closed by rememberSaveable(executionId) { mutableStateOf(emptyList<String>()) }
    // A step waiting on the user stays visible unless they fold it themselves.
    fun isOpen(group: StepGroup) = group.id in opened ||
        (group.id !in closed && group.steps.any { it.state == StepState.WAITING })
    val expanded = canExpand && (userChoice ?: (isWorking || introduced.isNotEmpty()))
    val scrollState = rememberScrollState()
    // Ticks only while something runs, to raise the card once a step turns long.
    val running = isWorking && timeline.steps.any { it.state == StepState.RUNNING }
    val now by produceState(System.currentTimeMillis(), running) {
        while (running) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }

    // In a bounded host, follow live work until the reader scrolls away from the end.
    var follow by remember(executionId) { mutableStateOf(true) }
    LaunchedEffect(scrollState) {
        snapshotFlow { scrollState.isScrollInProgress }
            .collect { scrolling -> if (!scrolling) follow = scrollState.value >= scrollState.maxValue }
    }
    LaunchedEffect(scrollState.maxValue, expanded) {
        if (expanded && isWorking && follow) scrollState.scrollTo(scrollState.maxValue)
    }

    fun waited(step: ActivityStep) = ApprovalClock.waitedBetween(executionId, step.startedAtMs, now)

    val panelDescription = stringResource(R.string.agent_trace_panel_description)
    Column(modifier.fillMaxWidth().semantics { contentDescription = panelDescription }) {
        val waitingOn = timeline.current?.takeIf { it.state == StepState.WAITING }
            ?.let { rememberStepDetail(executionId, it.actionId)?.label ?: stepLabel(it) }
        Header(timeline, expanded, canExpand, waitingOn) { userChoice = !expanded }
        AnimatedVisibility(visible = expanded) {
            val bound = if (maxListHeight == null) Modifier else Modifier.heightIn(max = maxListHeight).verticalScroll(scrollState)
            Column(Modifier.fillMaxWidth().testTag("agent-trace-list").then(bound)) {
                groups.forEach { group ->
                    val open = isOpen(group)
                    key(group.id) {
                        // The words that introduce a group stay readable when it is folded.
                        rememberStepDetail(executionId, group.steps.first().actionId)?.narration?.let { Narration(it) }
                        GroupHeader(group, open) {
                            opened = if (open) opened - group.id else opened + group.id
                            closed = if (open) closed + group.id else closed - group.id
                        }
                        if (!open) {
                            group.steps.filter { isLongTask(it, now, waited(it)) }.forEach { step ->
                                key(step.id) {
                                    val detail = rememberStepDetail(executionId, step.actionId)
                                    LongTaskCard(step, detail?.label ?: stepLabel(step), detail?.output.orEmpty(), now, waited(step)) {
                                        host.open(executionId, timeline, step.id)
                                    }
                                }
                            }
                        }
                        if (open) {
                            group.steps.forEach { step ->
                                key(step.id) {
                                    val detail = rememberStepDetail(executionId, step.actionId)
                                    StepRow(step, detail?.label, detail?.subject(), latest = step.id == timeline.steps.last().id) {
                                        host.open(executionId, timeline, step.id)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (timeline.outcome != RunOutcome.WORKING && canExpand) {
            ComputerEntry { host.openAchievements(executionId, timeline) }
        }
        // With its group folded, this line is the only sign of what is running.
        val current = timeline.current
        if (timeline.outcome == RunOutcome.WORKING && current != null &&
            (!expanded || (groups.lastOrNull()?.let(::isOpen) != true && !isLongTask(current, now, waited(current))))) {
            LiveLine(rememberStepDetail(executionId, current.actionId)?.label ?: stepLabel(current))
        }
    }

    if (sharedHost == null) ComputerSheetOutlet(host)
}

/** What the AIRI Computer is showing. Held above the list so scrolling or streaming keeps it open. */
@Stable
class ComputerSheetHost {
    private var executionId by mutableStateOf("")
    private var timeline by mutableStateOf<ActivityTimeline?>(null)
    /** Null follows the newest step. */
    private var pinnedStepId by mutableStateOf<String?>(null)
    private var tab by mutableStateOf(ComputerTab.SCREEN)

    fun open(executionId: String, timeline: ActivityTimeline, stepId: String) {
        // Opening the running step keeps following the run.
        show(executionId, timeline, ComputerTab.SCREEN, stepId.takeIf { it != timeline.current?.id })
    }

    fun openAchievements(executionId: String, timeline: ActivityTimeline) {
        show(executionId, timeline, ComputerTab.STEPS, null)
    }

    private fun show(executionId: String, timeline: ActivityTimeline, tab: ComputerTab, stepId: String?) {
        this.executionId = executionId
        this.timeline = timeline
        this.tab = tab
        this.pinnedStepId = stepId
    }

    /** Refreshes the open sheet; ignored for any other execution. */
    fun publish(executionId: String, timeline: ActivityTimeline) {
        if (this.timeline != null && executionId == this.executionId) this.timeline = timeline
    }

    @Composable
    internal fun Content(onOpenArtifact: ((String) -> Unit)?) {
        val shown = timeline ?: return
        AiriComputerSheet(
            executionId = executionId,
            timeline = shown,
            pinnedStepId = pinnedStepId,
            tab = tab,
            onTab = { tab = it },
            onPin = { pinnedStepId = it },
            onOpenArtifact = onOpenArtifact?.let { open -> { id -> close(); open(id) } },
            onDismiss = ::close,
        )
    }

    private fun close() { timeline = null; pinnedStepId = null }
}

val LocalComputerSheetHost = staticCompositionLocalOf<ComputerSheetHost?> { null }

@Composable
fun ComputerSheetOutlet(host: ComputerSheetHost, onOpenArtifact: ((String) -> Unit)? = null) {
    host.Content(onOpenArtifact)
}

/** The way back into a finished run's work: what it made, without hunting for the right row. */
@Composable
private fun ComputerEntry(onOpen: () -> Unit) {
    TextButton(onClick = onOpen, modifier = Modifier.testTag("agent-computer-entry")) {
        Icon(Icons.Outlined.TaskAlt, contentDescription = null, tint = traceColors().accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.computer_open_achievements))
    }
}

@Composable
private fun Header(timeline: ActivityTimeline, expanded: Boolean, canExpand: Boolean, waitingOn: String?, onToggle: () -> Unit) {
    val working = timeline.outcome == RunOutcome.WORKING
    val now by produceState(System.currentTimeMillis(), working) {
        while (working) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val end = if (working) now else timeline.endedAtMs
    val elapsed = if (timeline.startedAtMs > 0L) (end - timeline.startedAtMs).coerceAtLeast(0L) / 1_000L else 0L
    val duration = DateUtils.formatElapsedTime(elapsed)
    val title = when (timeline.outcome) {
        RunOutcome.WORKING -> stringResource(R.string.activity_working_for, duration)
        RunOutcome.WAITING -> stringResource(R.string.activity_paused, duration)
        RunOutcome.DONE ->
            if (elapsed > 0L) stringResource(R.string.activity_worked_for, duration)
            else stringResource(R.string.agent_lifecycle_response_ready)
        RunOutcome.DONE_WITH_ISSUES -> stringResource(R.string.activity_done_with_issues)
        RunOutcome.FAILED -> stringResource(R.string.activity_run_failed)
        RunOutcome.STOPPED -> stringResource(R.string.agent_lifecycle_status_cancelled)
    }
    val toggle = stringResource(
        if (expanded) R.string.agent_trace_collapse_panel else R.string.agent_trace_expand_panel,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent-trace-summary")
            .then(if (canExpand) Modifier.clickable(role = Role.Button, onClickLabel = toggle, onClick = onToggle) else Modifier)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!working) {
            OutcomeMark(timeline.outcome)
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = AiriTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("agent-trace-human-progress"),
            )
            if (timeline.outcome == RunOutcome.WAITING) {
                Text(
                    text = if (waitingOn == null) stringResource(R.string.agent_lifecycle_waiting_approval)
                    else stringResource(R.string.activity_waiting_on, waitingOn),
                    style = MaterialTheme.typography.bodySmall,
                    color = traceWarningColor(),
                )
            }
            timeline.problem?.let { problem ->
                Text(
                    text = stringResource(problemText(problem)),
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (timeline.planTotal > 0) {
            Text(
                text = "${timeline.planDone} / ${timeline.planTotal}",
                style = MaterialTheme.typography.labelMedium,
                color = AiriTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (timeline.failedCount > 0) {
            Text(
                text = stringResource(R.string.activity_failed_count, timeline.failedCount),
                style = MaterialTheme.typography.labelMedium,
                color = traceFailureColor(),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (canExpand) {
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = AiriTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp).size(20.dp),
            )
        }
    }
}

@Composable
private fun OutcomeMark(outcome: RunOutcome) {
    val (icon, tint) = when (outcome) {
        RunOutcome.WAITING -> Icons.Outlined.Pause to traceWarningColor()
        RunOutcome.DONE_WITH_ISSUES -> Icons.Outlined.PriorityHigh to traceWarningColor()
        RunOutcome.FAILED -> Icons.Outlined.PriorityHigh to traceFailureColor()
        RunOutcome.STOPPED -> Icons.Outlined.Remove to AiriTheme.colorScheme.onSurfaceVariant
        else -> Icons.Outlined.Check to traceSuccessColor()
    }
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
}

private fun introducedSteps(executionId: String, steps: List<ActivityStep>): Set<String> = steps
    .filter { LiveStepStore.get(executionId, it.actionId)?.narration != null }
    .mapTo(HashSet()) { it.id }

@Composable
private fun GroupHeader(group: StepGroup, open: Boolean, onToggle: () -> Unit) {
    val colors = traceColors()
    val labels = groupCounts(group.steps).take(3).map { (kind, count) -> groupLabel(kind, count) }
    val toggle = stringResource(if (open) R.string.agent_trace_collapse_panel else R.string.agent_trace_expand_panel)
    Row(
        Modifier
            .fillMaxWidth()
            .testTag("agent-trace-group")
            .clickable(role = Role.Button, onClickLabel = toggle, onClick = onToggle)
            .heightIn(min = 40.dp)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Same box and inset as a step row, so headers and rows share one icon column.
        Box(
            Modifier.size(22.dp).clip(AIRIShapes.md)
                .background(AiriTheme.colorScheme.onSurface.copy(alpha = 0.07f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(kindIcon(group.steps.first().kind), contentDescription = null, tint = colors.muted, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.width(8.dp))
        Text(
            labels.joinToString(" · "),
            fontSize = 14.sp,
            color = colors.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = null,
            tint = colors.muted,
            modifier = Modifier.padding(start = 6.dp).size(18.dp),
        )
        // Folding never hides that something failed.
        if (!open && group.failedCount > 0) {
            Text(
                stringResource(R.string.activity_failed_count, group.failedCount),
                fontSize = 13.sp,
                color = traceFailureColor(),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun groupLabel(kind: GroupKind, count: Int): String = when (kind) {
    GroupKind.PLAN -> stringResource(R.string.activity_group_plan)
    else -> pluralStringResource(
        when (kind) {
            GroupKind.SEARCH -> R.plurals.activity_count_search
            GroupKind.READ -> R.plurals.activity_count_read
            GroupKind.WRITE -> R.plurals.activity_count_write
            GroupKind.COMMAND -> R.plurals.activity_count_command
            else -> R.plurals.activity_count_tool
        },
        count, count,
    )
}

/** The agent's own words ahead of the actions they introduce. */
@Composable
private fun Narration(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge.copy(
            fontSize = 16.sp, lineHeight = 26.sp, textDirection = TextDirection.Content,
        ),
        color = traceColors().text,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    )
}

/**
 * The one task strip above the composer. While the run is live it follows the newest step; once it
 * ends it stays as the way back into the results until dismissed. Tapping opens the AIRI Computer.
 */
@Composable
fun ComputerWorkingBar(
    executionId: String,
    timeline: ActivityTimeline,
    host: ComputerSheetHost,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SideEffect { host.publish(executionId, timeline) }
    val working = timeline.outcome == RunOutcome.WORKING || timeline.outcome == RunOutcome.WAITING
    // A plain chat reply leaves nothing to go back to.
    if (!working && timeline.steps.none { it.kind != StepKind.INTERFACE && it.kind != StepKind.MEMORY }) return
    val step = timeline.current ?: timeline.steps.lastOrNull() ?: return
    val detail = rememberStepDetail(executionId, step.actionId)
    val now by produceState(System.currentTimeMillis(), working) {
        while (working) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val end = if (working) now else timeline.endedAtMs
    val elapsed = if (timeline.startedAtMs > 0L) (end - timeline.startedAtMs).coerceAtLeast(0L) / 1_000L else 0L
    val duration = DateUtils.formatElapsedTime(elapsed)
    val title = when (timeline.outcome) {
        RunOutcome.WORKING -> stringResource(R.string.activity_working_for, duration)
        RunOutcome.WAITING -> stringResource(R.string.activity_paused, duration)
        RunOutcome.DONE ->
            if (elapsed > 0L) stringResource(R.string.activity_worked_for, duration)
            else stringResource(R.string.agent_lifecycle_response_ready)
        RunOutcome.DONE_WITH_ISSUES -> stringResource(R.string.activity_done_with_issues)
        RunOutcome.FAILED -> stringResource(R.string.activity_run_failed)
        RunOutcome.STOPPED -> stringResource(R.string.agent_lifecycle_status_cancelled)
    }
    val tint = when (timeline.outcome) {
        RunOutcome.WORKING -> traceColors().accent
        RunOutcome.WAITING, RunOutcome.DONE_WITH_ISSUES -> traceWarningColor()
        RunOutcome.DONE -> traceSuccessColor()
        RunOutcome.FAILED -> traceFailureColor()
        RunOutcome.STOPPED -> traceColors().muted
    }
    Row(
        modifier
            .fillMaxWidth()
            .testTag("agent-working-bar")
            .clip(AIRIShapes.lg)
            .background(traceColors().surface)
            .border(1.dp, traceColors().frame, AIRIShapes.lg)
            .clickable(role = Role.Button) {
                if (working) host.open(executionId, timeline, step.id)
                else host.openAchievements(executionId, timeline)
            }
            .heightIn(min = 56.dp)
            .padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepThumbnail(detail, step.kind)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(tint))
                Spacer(Modifier.width(6.dp))
                Text(title, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                detail?.label ?: stepLabel(step),
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                color = AiriTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (timeline.planTotal > 0) {
            Text(
                stringResource(R.string.agent_docked_steps, timeline.planDone, timeline.planTotal),
                style = MaterialTheme.typography.labelSmall,
                color = AiriTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        if (working) {
            Icon(
                Icons.Outlined.ExpandLess,
                contentDescription = null,
                tint = traceColors().muted,
                modifier = Modifier.padding(horizontal = 12.dp).size(20.dp),
            )
        } else {
            IconButton(onClick = onDismiss) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.agent_docked_dismiss),
                    tint = traceColors().muted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** A miniature of the newest step's terminal text; its icon until there is any. */
@Composable
private fun StepThumbnail(detail: LiveStepDetail?, kind: StepKind) {
    val colors = traceColors()
    val preview = remember(detail) {
        val text = detail?.output?.ifBlank { null } ?: detail?.inputs?.get("command").orEmpty()
        text.trimEnd().takeLast(400).lines().takeLast(8).joinToString("\n")
    }
    Box(
        Modifier.padding(vertical = 4.dp).width(56.dp).height(40.dp).clip(AIRIShapes.md)
            .background(colors.code).padding(3.dp),
        contentAlignment = if (preview.isBlank()) Alignment.Center else Alignment.BottomStart,
    ) {
        if (preview.isBlank()) {
            Icon(kindIcon(kind), contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
        } else {
            Text(
                preview,
                color = colors.codeText,
                fontSize = 4.sp,
                lineHeight = 5.sp,
                fontFamily = FontFamily.Monospace,
                softWrap = false,
                // Decoration: the full text is in the AIRI Computer.
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
    }
}

/** A pulsing dot and what is happening now. */
@Composable
private fun LiveLine(text: String) {
    val alpha = rememberInfiniteTransition(label = "live").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "dot",
    )
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        // Read in the layer block: the pulse redraws the dot without recomposing every frame.
        Box(Modifier.size(10.dp).graphicsLayer { this.alpha = alpha.value }.clip(CircleShape).background(traceColors().accent))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = AiriTheme.colorScheme.onSurfaceVariant)
    }
}

/** One action on one line. The running one is framed, so the eye lands on it. */
@Composable
private fun StepRow(step: ActivityStep, purpose: String?, subject: String?, latest: Boolean, onOpen: () -> Unit) {
    val colors = traceColors()
    val label = stepLabel(step)
    // The model's words when it gave them; the icon still says what kind of action really ran.
    val text = purpose ?: if (subject == null) label else "$label: $subject"
    val status = stringResource(stateText(step.state))
    val running = step.state == StepState.RUNNING
    val framed = running || latest
    val completedIn = step.durationMs?.takeIf { framed && step.state == StepState.DONE && it >= 1_000L }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent-trace-event-${step.id}")
            .clip(AIRIShapes.md)
            .then(
                if (framed) Modifier.border(1.dp, colors.frame, AIRIShapes.lg)
                else Modifier,
            )
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = "$text. $status" }
            .heightIn(min = 40.dp)
            .padding(horizontal = 6.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(22.dp).clip(AIRIShapes.md)
                    .background(AiriTheme.colorScheme.onSurface.copy(alpha = 0.07f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(kindIcon(step.kind), contentDescription = null, tint = stateTint(step.state), modifier = Modifier.size(14.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = text,
                // An English description inside an Arabic screen keeps its own direction.
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, textDirection = TextDirection.Content),
                color = if (running) colors.text else colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            step.durationMs?.takeIf { it >= 1_000L }?.let {
                Text(
                    text = if (completedIn != null) {
                        stringResource(R.string.activity_completed_in, DateUtils.formatElapsedTime(completedIn / 1_000L))
                    } else {
                        stringResource(R.string.activity_seconds, (it / 1_000L).toInt())
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = AiriTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        val note = when (step.state) {
            StepState.FAILED -> stringResource(problemText(step.problem ?: StepProblem.GENERIC))
            StepState.INTERRUPTED -> stringResource(R.string.activity_step_interrupted)
            StepState.WAITING -> stringResource(R.string.agent_lifecycle_status_waiting)
            else -> null
        }
        if (note != null) {
            Text(
                note,
                style = MaterialTheme.typography.labelSmall,
                color = stateTint(step.state),
                modifier = Modifier.padding(start = 30.dp),
            )
        }
    }
}

/** Recomposes its caller only when this step's own detail changes, not on every store write. */
@Composable
private fun rememberStepDetail(executionId: String, actionId: String?): LiveStepDetail? {
    val details = remember(executionId, actionId) {
        LiveStepStore.revision.map { LiveStepStore.get(executionId, actionId) }.distinctUntilChanged()
    }
    val initial = remember(executionId, actionId) { LiveStepStore.get(executionId, actionId) }
    val detail by details.collectAsStateWithLifecycle(initialValue = initial)
    return detail
}

@Composable
private fun stateTint(state: StepState): Color = when (state) {
    StepState.FAILED -> traceFailureColor()
    StepState.WAITING -> traceWarningColor()
    else -> AiriTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun stepLabel(step: ActivityStep): String = when (step.kind) {
    // Plan steps and interface rows already carry a human title.
    StepKind.PLAN_STEP, StepKind.INTERFACE -> step.title
    StepKind.SEARCH -> stringResource(R.string.activity_step_search)
    StepKind.FILE_READ -> stringResource(R.string.activity_step_file_read)
    StepKind.FILE_WRITE -> stringResource(R.string.activity_step_file_write)
    StepKind.COMMAND -> stringResource(R.string.activity_step_command)
    StepKind.MEMORY -> stringResource(R.string.activity_step_memory)
    StepKind.TOOL -> stringResource(R.string.activity_step_tool, toolLabel(step.title))
    StepKind.CONNECTOR -> stringResource(R.string.activity_step_connector, step.title)
}

private fun kindIcon(kind: StepKind): ImageVector = when (kind) {
    StepKind.SEARCH -> Icons.Outlined.Search
    StepKind.FILE_READ -> Icons.Outlined.Description
    StepKind.FILE_WRITE -> Icons.Outlined.Edit
    StepKind.COMMAND -> Icons.Outlined.Terminal
    StepKind.TOOL -> Icons.Outlined.Build
    StepKind.CONNECTOR -> Icons.Outlined.Language
    StepKind.MEMORY -> Icons.Outlined.Memory
    StepKind.INTERFACE -> Icons.Outlined.AutoAwesome
    StepKind.PLAN_STEP -> Icons.Outlined.TaskAlt
}

internal fun stateText(state: StepState): Int = when (state) {
    StepState.RUNNING -> R.string.agent_lifecycle_status_running
    StepState.WAITING -> R.string.agent_lifecycle_status_waiting
    StepState.DONE -> R.string.agent_lifecycle_status_completed
    StepState.FAILED -> R.string.agent_lifecycle_status_failed
    StepState.INTERRUPTED -> R.string.activity_step_interrupted
}

internal fun problemText(problem: StepProblem): Int = when (problem) {
    StepProblem.TIMEOUT -> R.string.activity_problem_timeout
    StepProblem.NETWORK -> R.string.activity_problem_network
    StepProblem.PERMISSION -> R.string.activity_problem_permission
    StepProblem.INPUT -> R.string.activity_problem_input
    StepProblem.UNCONFIRMED -> R.string.activity_problem_unconfirmed
    StepProblem.UNAVAILABLE -> R.string.activity_problem_unavailable
    StepProblem.VERIFICATION -> R.string.activity_problem_verification
    StepProblem.GENERIC -> R.string.activity_problem_generic
}
