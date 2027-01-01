package com.airi.assistant.ui.activity

import com.airi.assistant.ui.theme.AiriTextTertiary
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.border
import com.airi.assistant.core.LiveStepDetail
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.material3.FilterChip
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.ai.agent.trace.AgentTraceManager
import com.airi.assistant.core.LiveStepStore
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.SemanticError
import com.airi.assistant.ui.theme.SemanticSuccess
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

/** Compact top-bar trigger with search and task information. Both are always available. */
@Composable
fun TaskInfoMenu(
    onSearch: () -> Unit,
    onTaskInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Outlined.Analytics,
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
                text = { Text(stringResource(R.string.task_info_title), color = AiriTheme.onBackground) },
                leadingIcon = { Icon(Icons.Outlined.Analytics, null, tint = AiriTheme.onSurfaceVariant) },
                onClick = { expanded = false; onTaskInfo() },
            )
        }
    }
}

private enum class TaskSection(val kind: TaskActionKind?, val label: Int, val icon: ImageVector) {
    WEB(TaskActionKind.WEB, R.string.task_metric_web, Icons.Outlined.Language),
    COMMANDS(TaskActionKind.COMMAND, R.string.task_metric_commands, Icons.Outlined.Terminal),
    CONNECTORS(TaskActionKind.CONNECTOR, R.string.task_metric_connectors, Icons.Outlined.Cloud),
    FILES(null, R.string.task_metric_files, Icons.Outlined.Description),
    OTHER(TaskActionKind.OTHER, R.string.task_metric_other_tools, Icons.Outlined.Extension),
}

private sealed interface TaskScreen {
    data object Overview : TaskScreen
    data object Runs : TaskScreen
    data object Background : TaskScreen
    data class Section(val section: TaskSection) : TaskScreen
    data class Detail(val runId: String, val actionId: String, val from: TaskScreen) : TaskScreen
}

private val TaskAction.listKey: String get() = "action-$runId-$actionId"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskInfoBottomSheet(
    sessionId: String,
    onOpenRun: (String) -> Unit,
    onOpenArtifact: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val traces by AgentTraceManager.instance.traces.collectAsStateWithLifecycle()
    val allArtifacts by ServiceLocator.artifactManager.allArtifacts.collectAsStateWithLifecycle()
    val history by TaskHistory.state.collectAsStateWithLifecycle()
    val summary = remember(traces, allArtifacts, history, sessionId) {
        summarizeTask(
            traces = traces,
            sessionId = sessionId,
            artifacts = allArtifacts.filter { it.sessionId == sessionId }
                .map { TaskFile(name = it.name, atMs = it.updatedAtMs, id = it.id) },
            history = history.records.values,
            targets = history.targets,
        )
    }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(summary.isRunning) {
        do {
            now = System.currentTimeMillis()
            delay(1_000L)
        } while (summary.isRunning)
    }
    var screen by remember(sessionId) { mutableStateOf<TaskScreen>(TaskScreen.Overview) }
    // One scroll position per screen, so going back returns to the same place.
    val listStates = remember(sessionId) { mutableMapOf<TaskScreen, LazyListState>() }
    val listState = listStates.getOrPut(screen) { LazyListState() }
    // An evicted run has its summary only; there is no log left to open.
    val openRun: (String) -> Unit = { runId ->
        if (traces.any { it.id == runId }) { onDismiss(); onOpenRun(runId) }
    }
    var failedOnly by remember(sessionId) { mutableStateOf(false) }
    fun openDetail(action: TaskAction) {
        screen = TaskScreen.Detail(action.runId, action.actionId, screen)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        containerColor = AiriTheme.surface,
    ) {
        // System back walks up the screens; only the overview closes the sheet.
        BackHandler(enabled = screen != TaskScreen.Overview) {
            screen = (screen as? TaskScreen.Detail)?.from ?: TaskScreen.Overview
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (val current = screen) {
                TaskScreen.Overview -> {
                    item { Header(summary, onDismiss) }
                    if (summary.isEmpty) {
                        item { Muted(stringResource(R.string.task_info_empty)) }
                    } else {
                        if (summary.actions.isNotEmpty()) {
                            item { BackgroundTasksRow(summary) { screen = TaskScreen.Background } }
                        }
                        val sections = TaskSection.entries.filter {
                            it != TaskSection.OTHER || summary.actionsOf(TaskActionKind.OTHER).isNotEmpty()
                        }
                        items(sections.chunked(2)) { pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { entry ->
                                    val count = entry.kind?.let { summary.actionsOf(it).size } ?: summary.fileCount
                                    MetricCard(entry, count, Modifier.weight(1f)) {
                                        screen = TaskScreen.Section(entry)
                                    }
                                }
                                if (pair.size == 1) Box(Modifier.weight(1f))
                            }
                        }
                        item { TotalsCard(summary, now) }
                        item { RatingRow(history.ratings[sessionId] ?: 0) { TaskHistory.rate(sessionId, it) } }
                        summary.createdAtMs?.let { created ->
                            item {
                                Text(
                                    stringResource(R.string.task_info_created_at, formatDateTime(created)),
                                    color = AiriTheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        item {
                            TextButton(onClick = { screen = TaskScreen.Runs }) {
                                Text(stringResource(R.string.task_info_runs, summary.runs.size))
                            }
                        }
                    }
                }

                TaskScreen.Runs -> {
                    item {
                        SubHeader(stringResource(R.string.task_info_runs, summary.runs.size)) {
                            screen = TaskScreen.Overview
                        }
                    }
                    items(summary.runs, key = { "run-${it.id}" }) { run ->
                        DetailRow(
                            title = run.title.ifBlank { stringResource(R.string.task_info_title) },
                            subtitle = "${stateLabel(run.state)} · ${formatDuration(run.durationMs(now))} · ${formatTime(run.startedAtMs)}",
                            accent = stateColor(run.state),
                        ) { openRun(run.id) }
                    }
                }

                TaskScreen.Background -> {
                    item { SubHeader(stringResource(R.string.task_background_title)) { screen = TaskScreen.Overview } }
                    val hasFailures = summary.actions.any { it.outcome == TaskActionOutcome.FAILED }
                    if (hasFailures) {
                        item {
                            FilterChip(
                                selected = failedOnly,
                                onClick = { failedOnly = !failedOnly },
                                label = { Text(stringResource(R.string.task_background_failed_only)) },
                            )
                        }
                    }
                    val onlyFailed = failedOnly && hasFailures
                    val running = if (onlyFailed) emptyList() else summary.runningActions
                    if (running.isNotEmpty()) {
                        item { SectionTitle(stringResource(R.string.task_background_running, running.size)) }
                        items(running, key = { it.listKey }) { action -> ActionCard(action, now) { openDetail(action) } }
                    }
                    val finished = summary.finishedActions.filter {
                        !onlyFailed || it.outcome == TaskActionOutcome.FAILED
                    }
                    if (finished.isNotEmpty()) {
                        item { SectionTitle(stringResource(R.string.task_background_finished, finished.size)) }
                        items(finished, key = { it.listKey }) { action -> ActionCard(action, now) { openDetail(action) } }
                    }
                }

                is TaskScreen.Section -> {
                    val section = current.section
                    val actions = section.kind?.let { summary.actionsOf(it) } ?: summary.writtenFiles
                    item { SubHeader(stringResource(section.label)) { screen = TaskScreen.Overview } }
                    if (section == TaskSection.FILES) {
                        items(summary.artifacts) { file ->
                            val open = file.id?.let { id -> { onDismiss(); onOpenArtifact(id) } }
                            DetailRow(file.name, formatTime(file.atMs), onClick = open)
                        }
                    }
                    items(actions.asReversed(), key = { it.listKey }) { action ->
                        ActionCard(action, now) { openDetail(action) }
                    }
                    if (actions.isEmpty() && (section != TaskSection.FILES || summary.artifacts.isEmpty())) {
                        item { Muted(stringResource(R.string.task_info_section_empty)) }
                    }
                }

                is TaskScreen.Detail -> {
                    val action = summary.actions.firstOrNull {
                        it.runId == current.runId && it.actionId == current.actionId
                    }
                    item {
                        SubHeader(action?.let { actionTitle(it) } ?: stringResource(R.string.task_info_title)) {
                            screen = current.from
                        }
                    }
                    if (action == null) {
                        item { Muted(stringResource(R.string.task_info_section_empty)) }
                    } else {
                        item { ActionDetail(action, now) }
                        if (traces.any { it.id == action.runId }) {
                            item {
                                TextButton(onClick = { openRun(action.runId) }) {
                                    Text(stringResource(R.string.task_detail_open_log))
                                }
                            }
                        }
                    }
                }
            }
            if (summary.truncated) item { Muted(stringResource(R.string.task_info_truncated)) }
            item { Box(Modifier.padding(bottom = 24.dp)) }
        }
    }
}

/** Reference layout: one line of title with the close button at the far end. */
@Composable
private fun Header(summary: TaskSummary, onDismiss: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Column(Modifier.weight(1f)) {
            val latest = summary.runs.firstOrNull()
            Text(
                latest?.title?.takeIf(String::isNotBlank) ?: stringResource(R.string.task_info_title),
                color = AiriTheme.onSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            latest?.let {
                val state = if (summary.isRunning) TaskRunState.RUNNING else it.state
                if (state != TaskRunState.COMPLETED) {
                    Text(stateLabel(state), color = stateColor(state) ?: AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                }
            }
        }
        IconButton(onClick = onDismiss) {
            Icon(Icons.Outlined.Close, stringResource(R.string.cd_close), tint = AiriTheme.onSurface)
        }
    }
}

@Composable
private fun SubHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Outlined.ArrowBack,
                stringResource(R.string.task_info_back),
                tint = AiriTheme.onSurface,
            )
        }
        Text(
            title,
            color = AiriTheme.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // The trailing padding balances the back button, so the title is truly centred.
            modifier = Modifier.weight(1f).padding(end = 48.dp),
        )
    }
}

/** The one card surface of this sheet: rounded, hairline border, ripple clipped to the shape. */
@Composable
private fun Modifier.taskCard(onClick: (() -> Unit)? = null): Modifier {
    val shape = RoundedCornerShape(16.dp)
    val card = clip(shape).background(AiriTheme.surfaceVariant).border(1.dp, AiriTheme.outline, shape)
    return if (onClick == null) card else card.clickable(onClick = onClick)
}

@Composable
private fun BackgroundTasksRow(summary: TaskSummary, onClick: () -> Unit) {
    val running = summary.runningActions.size
    val failed = summary.actions.count { it.outcome == TaskActionOutcome.FAILED }
    Row(
        Modifier.fillMaxWidth().taskCard(onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (running > 0) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            Icon(
                if (failed > 0) Icons.Outlined.ErrorOutline else Icons.Outlined.Check,
                null,
                tint = if (failed > 0) SemanticError else SemanticSuccess,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                stringResource(R.string.task_background_count, summary.actions.size),
                color = AiriTheme.onSurface,
                fontSize = 15.sp,
            )
            if (failed > 0) {
                Text(stringResource(R.string.task_background_failed, failed), color = SemanticError, fontSize = 12.sp)
            }
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = AiriTheme.onSurfaceVariant)
    }
}

private val TOOL_LABELS = mapOf(
    "web_search" to R.string.task_tool_web_search,
    "skill_web_search" to R.string.task_tool_web_search,
    "fetch_url" to R.string.task_tool_read_page,
    "skill_website_reader" to R.string.task_tool_read_page,
    "open_url" to R.string.task_tool_read_page,
    "terminal_execute" to R.string.task_tool_command,
    "write_file" to R.string.task_tool_write_file,
    "load_skill" to R.string.task_tool_load_skill,
    "read_screen" to R.string.task_tool_read_screen,
    "open_app" to R.string.task_tool_open_app,
    "memory_recall" to R.string.task_tool_memory,
    "render_ui" to R.string.task_tool_interface,
)

@Composable
internal fun toolLabel(tool: String): String {
    val label = TOOL_LABELS[tool]
        ?: R.string.task_tool_create_file.takeIf { tool.startsWith("generate_") }
    return label?.let { stringResource(it) }
        ?: tool.removePrefix("connector_").removePrefix("skill_").replace('_', ' ')
}

@Composable
private fun stepDetail(action: TaskAction): LiveStepDetail? {
    val revision by LiveStepStore.revision.collectAsStateWithLifecycle()
    return remember(revision, action.executionId, action.actionId) {
        LiveStepStore.get(action.executionId, action.actionId)
    }
}

@Composable
private fun actionTitle(action: TaskAction): String =
    narrationTitle(stepDetail(action)?.narration) ?: action.target ?: toolLabel(action.tool)

private fun actionIcon(kind: TaskActionKind): ImageVector = when (kind) {
    TaskActionKind.WEB -> Icons.Outlined.Language
    TaskActionKind.COMMAND -> Icons.Outlined.Terminal
    TaskActionKind.CONNECTOR -> Icons.Outlined.Cloud
    TaskActionKind.FILE -> Icons.Outlined.Description
    TaskActionKind.OTHER -> Icons.Outlined.Extension
}

/** Null when no duration was recorded, so none is made up. */
private fun actionDuration(action: TaskAction, now: Long): String? = when {
    action.outcome == TaskActionOutcome.RUNNING || action.outcome == TaskActionOutcome.WAITING -> formatDuration((now - action.startedAtMs).coerceAtLeast(0L))
    else -> action.durationMs?.let(::formatDuration)
}

@Composable
private fun ActionCard(action: TaskAction, now: Long, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().taskCard(onClick).heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(28.dp).border(1.dp, AiriTheme.onSurfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(7.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(actionIcon(action.kind), null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                actionTitle(action),
                color = AiriTheme.onSurface,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                    toolLabel(action.tool).takeIf { it != actionTitle(action) },
                    outcomeLabel(action.outcome),
                    actionDuration(action, now),
                ).joinToString("  |  "),
                color = if (action.outcome == TaskActionOutcome.FAILED) SemanticError else AiriTheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = AiriTheme.onSurfaceVariant)
    }
}

/** One background task: how long it worked, how it ended, what it received and what it returned. */
@Composable
private fun ActionDetail(action: TaskAction, now: Long) {
    val detail = stepDetail(action)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        actionDuration(action, now)?.let {
            Text(stringResource(R.string.task_detail_worked, it), color = AiriTheme.onSurface, fontSize = 14.sp)
        }
        val color = when (action.outcome) {
            TaskActionOutcome.SUCCEEDED -> SemanticSuccess
            TaskActionOutcome.FAILED -> SemanticError
            else -> AiriTheme.onSurfaceVariant
        }
        val status = if (action.outcome == TaskActionOutcome.SUCCEEDED) {
            stringResource(R.string.task_detail_done)
        } else {
            listOfNotNull(outcomeLabel(action.outcome), action.errorCode).joinToString(" · ")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (action.outcome) {
                TaskActionOutcome.SUCCEEDED -> Icon(Icons.Outlined.Check, null, tint = color, modifier = Modifier.size(20.dp))
                TaskActionOutcome.FAILED -> Icon(Icons.Outlined.ErrorOutline, null, tint = color, modifier = Modifier.size(20.dp))
                else -> Unit
            }
            Text(status, color = color, fontSize = 15.sp)
        }
        SectionTitle(stringResource(R.string.task_detail_result))
        val inputs = detail?.inputs.orEmpty()
        if (inputs.isNotEmpty()) {
            CodeBlock(
                inputs.entries.joinToString("\n") { (name, value) ->
                    if (name == "command" || inputs.size == 1) value else "$name: $value"
                },
            )
        }
        val before = detail?.before.orEmpty()
        if (before.isNotBlank()) {
            SectionTitle(stringResource(R.string.task_detail_before))
            CodeBlock(before)
        }
        val output = detail?.output.orEmpty()
        if (output.isNotBlank()) {
            CodeBlock(output)
        }
        when {
            action.outcome == TaskActionOutcome.WAITING -> Muted(stringResource(R.string.task_detail_waiting))
            action.outcome == TaskActionOutcome.RUNNING && output.isBlank() ->
                Muted(stringResource(R.string.task_detail_pending))
            // Details are bounded, so older steps keep their status only.
            inputs.isEmpty() && output.isBlank() -> Muted(stringResource(R.string.task_detail_unavailable))
        }
    }
}

/** Commands and output read left to right in every app language. */
@Composable
private fun CodeBlock(text: String) {
    val clipboard = LocalClipboardManager.current
    val copyLabel = stringResource(R.string.task_detail_copy)
    // Laid out left to right as a whole, so the copy button stays clear of where lines start.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxWidth().taskCard()) {
            SelectionContainer {
                Text(
                    text,
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    fontFamily = FontFamily.Monospace,
                    style = TextStyle(textDirection = TextDirection.Ltr),
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, top = 14.dp, end = 40.dp, bottom = 14.dp),
                )
            }
            IconButton(
                onClick = { clipboard.setText(AnnotatedString(text)) },
                modifier = Modifier.align(Alignment.TopEnd).size(40.dp),
            ) {
                Icon(
                    Icons.Outlined.ContentCopy,
                    copyLabel,
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun RatingRow(stars: Int, onRate: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.task_info_rate),
            color = AiriTheme.onSurface,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f),
        )
        for (value in 1..5) {
            IconButton(onClick = { onRate(value) }, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = if (value <= stars) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    contentDescription = "$value/5",
                    tint = if (value <= stars) AiriTheme.onSurface else AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/** Targets of one run's tool actions, shown in the run log. Renders nothing when none were kept. */
@Composable
fun RunTargetsSection(executionId: String) {
    val history by TaskHistory.state.collectAsStateWithLifecycle()
    val targets = history.targets.filterKeys { it.substringBefore('|') == executionId }.values.toList()
    if (targets.isEmpty()) return
    var expanded by remember(executionId) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(AiriTheme.surfaceVariant, RoundedCornerShape(14.dp))
            .clickable { expanded = !expanded }.padding(12.dp),
    ) {
        Text(stringResource(R.string.task_info_targets, targets.size), color = AiriTheme.onSurface, fontSize = 14.sp)
        if (expanded) targets.forEach { target ->
            Text(target, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun TotalsCard(summary: TaskSummary, now: Long) {
    Column(
        Modifier.fillMaxWidth().taskCard().padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        val tokens = summary.inputTokens + summary.outputTokens
        if (tokens > 0L) {
            val prefix = if (summary.tokensEstimated) "≈ " else ""
            TotalLine(
                Icons.Outlined.AutoAwesome,
                stringResource(R.string.task_info_tokens),
                "$prefix$tokens",
            )
        }
        // A missing price is shown as unavailable, never as zero.
        val costs = summary.billedByCurrency.map { "${it.value} ${it.key}" } +
            summary.estimatedByCurrency.map { "≈ ${it.value} ${it.key}" }
        if (costs.isNotEmpty()) {
            val partial = if (summary.unpricedTurns > 0) " · " + stringResource(R.string.task_info_cost_partial) else ""
            TotalLine(Icons.Outlined.Analytics, stringResource(R.string.task_info_cost), costs.joinToString(" + ") + partial)
        }
        if (tokens > 0L || costs.isNotEmpty()) {
            HorizontalDivider(color = AiriTheme.onSurfaceVariant.copy(alpha = 0.2f))
        }
        TotalLine(
            Icons.Outlined.Schedule,
            stringResource(R.string.task_info_working_time),
            formatDuration(summary.workingMs(now)),
        )
    }
}

@Composable
private fun TotalLine(icon: ImageVector, label: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = AiriTheme.onSurface, modifier = Modifier.size(20.dp))
        Text(
            label,
            color = AiriTheme.onSurface,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
        )
        Text(value, color = AiriTheme.onSurface, fontSize = 16.sp)
    }
}

@Composable
private fun MetricCard(section: TaskSection, value: Int, modifier: Modifier, onClick: () -> Unit) {
    // A minimum, not a fixed height: large system fonts must not clip the number.
    Box(modifier.taskCard(onClick).heightIn(min = 92.dp)) {
        Icon(
            section.icon,
            null,
            tint = AiriTextTertiary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(40.dp),
        )
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(section.label),
                color = AiriTheme.onSurface,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(value.toString(), color = AiriTheme.onSurface, fontSize = 18.sp)
        }
    }
}

@Composable
private fun DetailRow(title: String, subtitle: String, accent: Color? = null, onClick: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().taskCard(onClick).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Text(title, color = AiriTheme.onSurface, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(subtitle, color = accent ?: AiriTheme.onSurfaceVariant, fontSize = 12.sp)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = AiriTheme.onSurface, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun Muted(text: String) {
    Text(text, color = AiriTheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun stateLabel(state: TaskRunState): String = stringResource(
    when (state) {
        TaskRunState.RUNNING -> R.string.task_state_running
        TaskRunState.COMPLETED -> R.string.task_state_completed
        TaskRunState.COMPLETED_WITH_ERRORS -> R.string.task_state_completed_errors
        TaskRunState.FAILED -> R.string.task_state_failed
        TaskRunState.CANCELLED -> R.string.task_state_cancelled
        TaskRunState.TIMED_OUT -> R.string.task_state_timed_out
        TaskRunState.INTERRUPTED -> R.string.task_state_interrupted
    },
)

@Composable
private fun stateColor(state: TaskRunState): Color? = when (state) {
    TaskRunState.COMPLETED -> SemanticSuccess
    TaskRunState.FAILED, TaskRunState.TIMED_OUT, TaskRunState.INTERRUPTED, TaskRunState.COMPLETED_WITH_ERRORS -> SemanticError
    TaskRunState.RUNNING, TaskRunState.CANCELLED -> null
}

@Composable
private fun outcomeLabel(outcome: TaskActionOutcome): String = stringResource(
    when (outcome) {
        TaskActionOutcome.RUNNING -> R.string.task_state_running
        TaskActionOutcome.WAITING -> R.string.task_state_waiting
        TaskActionOutcome.SUCCEEDED -> R.string.task_outcome_succeeded
        TaskActionOutcome.FAILED -> R.string.task_state_failed
        TaskActionOutcome.CANCELLED -> R.string.task_state_cancelled
        TaskActionOutcome.UNKNOWN -> R.string.task_outcome_unknown
    },
)

private fun formatDuration(ms: Long): String {
    val seconds = ms / 1_000L
    return when {
        seconds < 60 -> "${seconds}s"
        seconds < 3_600 -> "${seconds / 60}m ${seconds % 60}s"
        else -> "${seconds / 3_600}h ${(seconds % 3_600) / 60}m"
    }
}

private fun formatTime(ms: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))

private fun formatDateTime(ms: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))
