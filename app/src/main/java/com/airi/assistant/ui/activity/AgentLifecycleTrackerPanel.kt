package com.airi.assistant.ui.activity

import com.airi.assistant.computer.capture.ScreenCaptureService
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import android.graphics.Bitmap
import android.text.format.DateUtils
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import com.airi.assistant.ui.run.CodeDiffViewer
import com.airi.assistant.ui.run.HighlightedCode
import com.airi.assistant.ui.run.code.LineDiff
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.Slider
import androidx.compose.runtime.key
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.core.LiveStepDetail
import com.airi.assistant.core.LiveStepStore
import com.airi.assistant.core.subject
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
) {
    if (projection.events.isEmpty() && !isWorking) return
    val timeline = remember(projection, isWorking) { buildActivityTimeline(projection, isWorking) }
    val executionId = projection.events.firstOrNull()?.executionId.orEmpty()
    // Open while the work is live, folded once done; an explicit tap wins over both.
    var userChoice by rememberSaveable(executionId) { mutableStateOf<Boolean?>(null) }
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
    var folded by rememberSaveable(executionId) { mutableStateOf(emptyList<String>()) }
    val rowCount = groups.sumOf { 1 + if (it.id in folded) 0 else it.steps.size }
    val expanded = canExpand && (userChoice ?: isWorking)
    val listState = rememberLazyListState()

    // Follow live work until the reader scrolls away from the end. Decided when a scroll settles, so
    // several steps arriving at once do not break it.
    var follow by remember(executionId) { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .collect { scrolling -> if (!scrolling) follow = !listState.canScrollForward }
    }
    LaunchedEffect(timeline.steps.size, expanded) {
        if (expanded && isWorking && follow && rowCount > 0) listState.scrollToItem(rowCount - 1)
    }

    val panelDescription = stringResource(R.string.agent_trace_panel_description)
    Column(modifier.fillMaxWidth().semantics { contentDescription = panelDescription }) {
        Header(timeline, expanded, canExpand) { userChoice = !expanded }
        AnimatedVisibility(visible = expanded) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().testTag("agent-trace-list").heightIn(max = 320.dp),
            ) {
                groups.forEach { group ->
                    val open = group.id !in folded
                    item(key = "group:${group.id}") {
                        Column {
                            // The words that introduce a group stay readable when it is folded.
                            val first = group.steps.first()
                            rememberStepDetail(executionId, first.actionId)?.narration?.let { Narration(it) }
                            GroupHeader(group, open) {
                                folded = if (open) folded + group.id else folded - group.id
                            }
                        }
                    }
                    if (open) {
                        items(group.steps, key = { it.id }) { step ->
                            val detail = rememberStepDetail(executionId, step.actionId)
                            StepRow(step, detail?.subject(), latest = step.id == timeline.steps.last().id) {
                                host.open(executionId, timeline, step.id)
                            }
                        }
                    }
                }
            }
        }
        // Open, the framed row already says what is running; the chat shows its own thinking row.
        val current = timeline.current
        if (timeline.outcome == RunOutcome.WORKING && !expanded && current != null) {
            LiveLine(stepLabel(current))
        }
    }

    if (sharedHost == null) ComputerSheetOutlet(host)
}

/** Which step the AIRI Computer is showing. Held above the list so scrolling or streaming keeps it open. */
@Stable
class ComputerSheetHost {
    private var executionId by mutableStateOf("")
    private var stepId by mutableStateOf<String?>(null)
    private var timeline by mutableStateOf<ActivityTimeline?>(null)

    fun open(executionId: String, timeline: ActivityTimeline, stepId: String) {
        this.executionId = executionId
        this.timeline = timeline
        this.stepId = stepId
    }

    /** Refreshes the open sheet; ignored for any other execution. */
    fun publish(executionId: String, timeline: ActivityTimeline) {
        if (stepId != null && executionId == this.executionId) this.timeline = timeline
    }

    internal fun content(): Triple<String, ActivityTimeline, String>? {
        val step = stepId ?: return null
        val shown = timeline ?: return null
        return Triple(executionId, shown, step)
    }

    internal fun select(id: String) { stepId = id }
    internal fun close() { stepId = null; timeline = null }
}

val LocalComputerSheetHost = staticCompositionLocalOf<ComputerSheetHost?> { null }

@Composable
fun ComputerSheetOutlet(host: ComputerSheetHost) {
    val (executionId, timeline, stepId) = host.content() ?: return
    AiriComputerSheet(executionId, timeline, stepId, onSelect = host::select, onDismiss = host::close)
}

@Composable
private fun Header(timeline: ActivityTimeline, expanded: Boolean, canExpand: Boolean, onToggle: () -> Unit) {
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
        RunOutcome.WAITING -> stringResource(R.string.agent_lifecycle_waiting_approval)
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
        RunOutcome.WAITING -> Icons.Outlined.HourglassEmpty to traceWarningColor()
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
    val labels = group.steps.map { groupLabel(it.kind) }.distinct().take(3).map { stringResource(it) }
    val toggle = stringResource(if (open) R.string.agent_trace_collapse_panel else R.string.agent_trace_expand_panel)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = toggle, onClick = onToggle)
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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

private fun groupLabel(kind: StepKind): Int = when (kind) {
    StepKind.SEARCH -> R.string.activity_group_search
    StepKind.FILE_READ -> R.string.activity_group_read
    StepKind.FILE_WRITE -> R.string.activity_group_write
    StepKind.COMMAND -> R.string.activity_group_command
    StepKind.PLAN_STEP -> R.string.activity_group_plan
    StepKind.TOOL, StepKind.CONNECTOR, StepKind.MEMORY, StepKind.INTERFACE -> R.string.activity_group_tools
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

/** "Working" strip above the composer; tapping it follows the newest step in the AIRI Computer. */
@Composable
fun ComputerWorkingBar(
    executionId: String,
    timeline: ActivityTimeline,
    host: ComputerSheetHost,
    modifier: Modifier = Modifier,
) {
    SideEffect { host.publish(executionId, timeline) }
    if (timeline.outcome != RunOutcome.WORKING && timeline.outcome != RunOutcome.WAITING) return
    val step = timeline.current ?: timeline.steps.lastOrNull() ?: return
    Row(
        modifier
            .fillMaxWidth()
            .testTag("agent-working-bar")
            .clip(AIRIShapes.md)
            .background(traceColors().surface)
            .clickable(role = Role.Button) { host.open(executionId, timeline, step.id) }
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepThumbnail(rememberStepDetail(executionId, step.actionId), step.kind)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(10.dp).clip(CircleShape).background(traceColors().accent))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.activity_working_bar), style = MaterialTheme.typography.labelMedium)
            Text(
                stepLabel(step),
                style = MaterialTheme.typography.bodySmall,
                color = AiriTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
private fun StepRow(step: ActivityStep, subject: String?, latest: Boolean, onOpen: () -> Unit) {
    val colors = traceColors()
    val label = stepLabel(step)
    val text = if (subject == null) label else "$label: $subject"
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

/** A step-by-step viewer of what each tool was asked and what it returned. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiriComputerSheet(
    executionId: String,
    timeline: ActivityTimeline,
    stepId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val index = timeline.steps.indexOfFirst { it.id == stepId }
    val step = timeline.steps.getOrNull(index)
    if (step == null) {
        LaunchedEffect(stepId) { onDismiss() }
        return
    }
    val detail = rememberStepDetail(executionId, step.actionId)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.activity_computer_title), style = MaterialTheme.typography.titleMedium)
            Text(
                "${stepLabel(step)} · ${stringResource(stateText(step.state))}",
                style = MaterialTheme.typography.bodySmall,
                color = stateTint(step.state),
            )
            val address = detail?.inputs?.let { it["url"] ?: it["query"] }
            if (address != null) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp).clip(AIRIShapes.md)
                        .background(AiriTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        address,
                        style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                detail?.subject()?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val frameRevision by ScreenCaptureService.stepFrames.revision.collectAsStateWithLifecycle()
            val frame = remember(frameRevision, executionId, step.actionId) {
                ScreenCaptureService.stepFrames.get(executionId, step.actionId)
            }
            frame?.let { StepScreenshot(it.image) }
            var fileTab by rememberSaveable(step.id) { mutableStateOf(0) }
            if (detail?.after != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(R.string.run_code_diff, R.string.run_code_original, R.string.run_code_content)
                        .forEachIndexed { tab, label ->
                            FilterChip(
                                selected = fileTab == tab,
                                onClick = { fileTab = tab },
                                label = { Text(stringResource(label)) },
                            )
                        }
                }
            }
            Spacer(Modifier.height(12.dp))
            // Each step starts at its own top.
            val scroll = key(step.id, fileTab) { rememberScrollState() }
            Column(
                Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 360.dp)
                    .clip(AIRIShapes.md)
                    .background(traceColors().code)
                    .verticalScroll(scroll)
                    .padding(12.dp),
            ) {
                val inputs = detail?.inputs.orEmpty()
                val output = detail?.output.orEmpty()
                val after = detail?.after
                if (after != null) {
                    val before = detail?.before.orEmpty()
                    val fileName = detail?.subject().orEmpty()
                    when (fileTab) {
                        0 -> {
                            val diff = remember(before, after) { LineDiff.view(before, after) }
                            CodeDiffViewer(diff)
                        }
                        1 -> HighlightedCode(before, fileName)
                        else -> HighlightedCode(after, fileName)
                    }
                    if (before.length >= LiveStepStore.MAX_CHARS || after.length >= LiveStepStore.MAX_CHARS) {
                        Text(stringResource(R.string.run_code_diff_truncated), style = MaterialTheme.typography.labelSmall)
                    }
                } else if (inputs.isEmpty() && output.isEmpty()) {
                    Text(stringResource(R.string.activity_computer_empty), style = MaterialTheme.typography.bodySmall)
                } else {
                    SelectionContainer {
                        Column {
                            inputs.forEach { (key, value) -> CodeText("$key: $value") }
                            if (inputs.isNotEmpty() && output.isNotEmpty()) Spacer(Modifier.height(12.dp))
                            if (output.isNotEmpty()) CodeText(output)
                        }
                    }
                }
            }
            if (timeline.steps.size > 1) {
                Slider(
                    value = index.toFloat(),
                    onValueChange = { value ->
                        timeline.steps.getOrNull(value.roundToInt())?.let { onSelect(it.id) }
                    },
                    valueRange = 0f..timeline.steps.lastIndex.toFloat(),
                )
            }
            val live = timeline.current
            if (live != null && live.id != step.id) {
                TextButton(onClick = { onSelect(live.id) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.activity_computer_live))
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = index > 0, onClick = { onSelect(timeline.steps[index - 1].id) }) {
                    Text(stringResource(R.string.activity_previous))
                }
                Text(
                    "${index + 1} / ${timeline.steps.size}",
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = index < timeline.steps.lastIndex,
                    onClick = { onSelect(timeline.steps[index + 1].id) },
                ) { Text(stringResource(R.string.activity_next)) }
            }
        }
    }
}

/** The screen as it was just after this step, or why it is not shown. */
@Composable
private fun StepScreenshot(image: Bitmap?) {
    if (image == null) {
        Text(
            stringResource(R.string.computer_use_frame_hidden),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        return
    }
    Image(
        bitmap = image.asImageBitmap(),
        contentDescription = stringResource(R.string.computer_use_frame_description),
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().height(220.dp).padding(top = 8.dp),
    )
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
private fun CodeText(text: String) {
    Text(
        text,
        color = traceColors().codeText,
        style = MaterialTheme.typography.bodySmall.copy(
            fontFamily = FontFamily.Monospace,
            textDirection = TextDirection.Content,
        ),
    )
}

@Composable
private fun stateTint(state: StepState): Color = when (state) {
    StepState.FAILED -> traceFailureColor()
    StepState.WAITING -> traceWarningColor()
    else -> AiriTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun stepLabel(step: ActivityStep): String = when (step.kind) {
    // Plan steps and interface rows already carry a human title.
    StepKind.PLAN_STEP, StepKind.INTERFACE -> step.title
    StepKind.SEARCH -> stringResource(R.string.activity_step_search)
    StepKind.FILE_READ -> stringResource(R.string.activity_step_file_read)
    StepKind.FILE_WRITE -> stringResource(R.string.activity_step_file_write)
    StepKind.COMMAND -> stringResource(R.string.activity_step_command)
    StepKind.MEMORY -> stringResource(R.string.activity_step_memory)
    StepKind.TOOL -> stringResource(R.string.activity_step_tool, step.title)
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

private fun stateText(state: StepState): Int = when (state) {
    StepState.RUNNING -> R.string.agent_lifecycle_status_running
    StepState.WAITING -> R.string.agent_lifecycle_status_waiting
    StepState.DONE -> R.string.agent_lifecycle_status_completed
    StepState.FAILED -> R.string.agent_lifecycle_status_failed
    StepState.INTERRUPTED -> R.string.activity_step_interrupted
}

private fun problemText(problem: StepProblem): Int = when (problem) {
    StepProblem.TIMEOUT -> R.string.activity_problem_timeout
    StepProblem.NETWORK -> R.string.activity_problem_network
    StepProblem.PERMISSION -> R.string.activity_problem_permission
    StepProblem.INPUT -> R.string.activity_problem_input
    StepProblem.UNCONFIRMED -> R.string.activity_problem_unconfirmed
    StepProblem.UNAVAILABLE -> R.string.activity_problem_unavailable
    StepProblem.VERIFICATION -> R.string.activity_problem_verification
    StepProblem.GENERIC -> R.string.activity_problem_generic
}
