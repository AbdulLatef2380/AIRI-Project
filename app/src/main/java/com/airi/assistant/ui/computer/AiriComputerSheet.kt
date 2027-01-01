package com.airi.assistant.ui.computer

import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import kotlin.math.roundToInt
import androidx.compose.material3.Slider
import com.airi.assistant.ui.theme.AiriLive
import androidx.compose.foundation.layout.fillMaxSize
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.agent.browser.BrowserUserTakeoverCoordinator
import com.airi.assistant.agent.loop.tool.AgentFileCard
import com.airi.assistant.agent.loop.tool.AgentFileCards
import com.airi.assistant.agent.loop.tool.AgentFileExporter
import com.airi.assistant.agent.loop.tool.AgentFileHistory
import com.airi.assistant.computer.capture.ScreenCaptureService
import com.airi.assistant.core.LiveStepDetail
import com.airi.assistant.core.LiveStepStore
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.core.RunControl
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.loop.verification.PythonSyntaxChecker
import com.airi.assistant.ui.activity.ActivityStep
import com.airi.assistant.ui.activity.ActivityTimeline
import com.airi.assistant.ui.activity.StepKind
import com.airi.assistant.ui.activity.StepState
import com.airi.assistant.ui.activity.problemText
import com.airi.assistant.ui.activity.stateText
import com.airi.assistant.ui.activity.stepLabel
import com.airi.assistant.ui.activity.traceColors
import com.airi.assistant.ui.run.CodeDiffViewer
import com.airi.assistant.ui.run.HighlightedCode
import com.airi.assistant.ui.run.code.LineDiff
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriKindCommand
import com.airi.assistant.ui.theme.AiriKindFile
import com.airi.assistant.ui.theme.AiriKindMemory
import com.airi.assistant.ui.theme.AiriKindWeb
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.trace.traceFailureColor
import com.airi.assistant.ui.trace.traceSuccessColor
import com.airi.assistant.ui.trace.traceWarningColor
import com.airi.assistant.workspace.ArtifactManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * AIRI Computer: the workshop of one run. "Screen" shows the step as the tool saw it (web, terminal,
 * editor), "Achievements" collects what the run produced, "Steps" is the full log. The coloured rail
 * under the screen is the whole run at a glance; each segment is one step.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiriComputerSheet(
    executionId: String,
    timeline: ActivityTimeline,
    /** Null follows the newest step. */
    pinnedStepId: String?,
    tab: ComputerTab,
    onTab: (ComputerTab) -> Unit,
    onPin: (String?) -> Unit,
    onOpenArtifact: ((String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val step = shownStep(timeline.steps, pinnedStepId)
    if (step == null) {
        LaunchedEffect(executionId) { onDismiss() }
        return
    }
    val context = LocalContext.current
    val revision by LiveStepStore.revision.collectAsStateWithLifecycle()
    // Reloaded when the run records something, so a live run's writes appear without reopening.
    val snapshots by produceState(emptyList<AgentFileHistory.Snapshot>(), executionId, revision) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                AgentFileHistory.load(File(context.filesDir, AgentFileHistory.DIRECTORY_NAME), executionId)
            }.getOrDefault(emptyList())
        }
    }
    val artifacts = rememberRunArtifacts(executionId)
    val achievements = remember(timeline.steps, snapshots, revision) {
        buildAchievements(timeline.steps, { LiveStepStore.get(executionId, it) }, snapshots)
    }
    val bodyHeight = (LocalConfiguration.current.screenHeightDp * 0.62f).dp

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = AiriTheme.surface,
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("airi-computer")) {
            SheetHeader(timeline, achievements, artifacts)
            // A tab with nothing in it is not offered.
            val hasResults = achievements.files.isNotEmpty() || achievements.commands.isNotEmpty() ||
                achievements.sources.isNotEmpty() || artifacts.isNotEmpty()
            val tabs = listOfNotNull(
                ComputerTab.STEPS,
                ComputerTab.SCREEN,
                ComputerTab.ACHIEVEMENTS.takeIf { hasResults },
                ComputerTab.TASKS.takeIf { hasTasks() },
            )
            val current = if (tab in tabs) tab else ComputerTab.STEPS
            PrimaryTabRow(selectedTabIndex = tabs.indexOf(current), containerColor = Color.Transparent) {
                tabs.forEach { entry ->
                    Tab(
                        selected = entry == current,
                        onClick = { onTab(entry) },
                        text = { Text(stringResource(tabLabel(entry)), maxLines = 1) },
                    )
                }
            }
            ApprovalCard(executionId)
            Column(Modifier.fillMaxWidth().height(bodyHeight)) {
                when (current) {
                    ComputerTab.SCREEN -> ScreenPane(executionId, timeline, step, pinnedStepId != null, snapshots, onPin)
                    ComputerTab.ACHIEVEMENTS -> AchievementsPane(achievements, artifacts, onOpenArtifact) {
                        onPin(it)
                        onTab(ComputerTab.SCREEN)
                    }
                    ComputerTab.TASKS -> TasksPane()
                    ComputerTab.STEPS -> StepsPane(executionId, timeline.steps, step.id, timeline.current != null) {
                        onPin(it)
                        onTab(ComputerTab.SCREEN)
                    }
                }
            }
        }
    }
}

private fun tabLabel(tab: ComputerTab): Int = when (tab) {
    ComputerTab.SCREEN -> R.string.computer_tab_screen
    ComputerTab.ACHIEVEMENTS -> R.string.computer_tab_achievements
    ComputerTab.STEPS -> R.string.computer_tab_steps
    ComputerTab.TASKS -> R.string.computer_tab_tasks
}

@Composable
private fun rememberRunArtifacts(executionId: String): List<ArtifactManager.Artifact> {
    val source: StateFlow<List<ArtifactManager.Artifact>> = remember {
        // Previews and tests have no workspace; the computer then simply lists none.
        runCatching { ServiceLocator.artifactManager.allArtifacts }.getOrElse { MutableStateFlow(emptyList()) }
    }
    val all by source.collectAsStateWithLifecycle()
    return remember(all, executionId) {
        all.filter { it.runId == executionId || it.taskRunId == executionId || it.sourceExecutionId == executionId }
    }
}

@Composable
private fun SheetHeader(
    timeline: ActivityTimeline,
    achievements: Achievements,
    artifacts: List<ArtifactManager.Artifact>,
) {
    val context = LocalContext.current
    val report = reportText(achievements, artifacts)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.activity_computer_title), style = MaterialTheme.typography.titleMedium)
            Text(
                timeline.current?.let { now ->
                    stringResource(R.string.computer_working_step, timeline.steps.indexOfFirst { it.id == now.id } + 1, timeline.steps.size)
                } ?: stringResource(R.string.computer_progress, achievements.doneSteps, achievements.totalSteps),
                style = MaterialTheme.typography.labelMedium,
                color = if (timeline.failedCount > 0) traceWarningColor() else AiriTheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = { shareText(context, report) }) {
            Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.computer_share_report))
        }
    }
}

@Composable
private fun reportText(achievements: Achievements, artifacts: List<ArtifactManager.Artifact>): String {
    val title = stringResource(R.string.activity_computer_title)
    val progress = stringResource(R.string.computer_progress, achievements.doneSteps, achievements.totalSteps)
    val files = stringResource(R.string.computer_section_files)
    val made = stringResource(R.string.computer_section_deliverables)
    val commands = stringResource(R.string.computer_section_commands)
    val sources = stringResource(R.string.computer_section_sources)
    return buildString {
        appendLine("$title: $progress")
        if (achievements.files.isNotEmpty()) {
            appendLine().appendLine(files)
            achievements.files.forEach { appendLine("- ${it.name} (+${it.added} −${it.removed})") }
        }
        if (artifacts.isNotEmpty()) {
            appendLine().appendLine(made)
            artifacts.forEach { appendLine("- ${it.name}") }
        }
        if (achievements.commands.isNotEmpty()) {
            appendLine().appendLine(commands)
            achievements.commands.forEach { appendLine("- ${it.command.lineSequence().first().take(160)}") }
        }
        val links = achievements.sources.flatMap { it.links }.distinct()
        if (links.isNotEmpty()) {
            appendLine().appendLine(sources)
            links.forEach { appendLine("- $it") }
        }
    }.trim()
}

// ── Screen ───────────────────────────────────────────────────────────────────

@Composable
private fun ScreenPane(
    executionId: String,
    timeline: ActivityTimeline,
    step: ActivityStep,
    pinned: Boolean,
    snapshots: List<AgentFileHistory.Snapshot>,
    onPin: (String?) -> Unit,
) {
    val revision by LiveStepStore.revision.collectAsStateWithLifecycle()
    val detail = remember(revision, executionId, step.actionId) { LiveStepStore.get(executionId, step.actionId) }
    val surface = surfaceFor(step.kind, detail)
    val index = timeline.steps.indexOfFirst { it.id == step.id }

    Column(Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(kindIconFor(step.kind), contentDescription = null, tint = kindColor(step.kind), modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(detail?.label ?: stepLabel(step), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(stateText(step.state)) + (step.durationMs?.takeIf { it >= 1_000L }
                        ?.let { " · " + DateUtils.formatElapsedTime(it / 1_000L) } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = stateColor(step.state),
                )
            }
        }
        if (step.state == StepState.FAILED) {
            step.problem?.let { problem ->
                Text(
                    stringResource(problemText(problem)),
                    style = MaterialTheme.typography.bodySmall,
                    color = traceFailureColor(),
                    modifier = Modifier.fillMaxWidth().clip(AIRIShapes.md)
                        .background(traceFailureColor().copy(alpha = 0.10f)).padding(10.dp),
                )
            }
            val context = LocalContext.current
            val report = listOfNotNull(
                detail?.label ?: stepLabel(step),
                step.problem?.let { stringResource(problemText(it)) },
                detail?.output?.takeIf(String::isNotBlank),
            ).joinToString("\n")
            Text(
                stringResource(R.string.computer_kept_steps, timeline.steps.count { it.state == StepState.DONE }),
                style = MaterialTheme.typography.labelMedium,
                color = AiriTheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            Row {
                TextButton(onClick = { copyText(context, "AIRI", report) }) {
                    Text(stringResource(R.string.computer_copy_error))
                }
                if (timeline.current == null) {
                    var asked by rememberSaveable(step.id) { mutableStateOf(false) }
                    val prompt = stringResource(R.string.computer_continue_prompt, detail?.label ?: stepLabel(step))
                    TextButton(enabled = !asked, onClick = { asked = RunControl.followUps.tryEmit(prompt) }) {
                        Text(stringResource(R.string.computer_continue))
                    }
                }
            }
        }
        // The screen: a framed window holding what this step shows. Each step starts at its own top.
        key(step.id) {
            Column(
                Modifier.fillMaxWidth().weight(1f).clip(AIRIShapes.md)
                    .border(1.dp, traceColors().frame, AIRIShapes.md)
                    .verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag("airi-computer-screen"),
            ) {
                StepFrame(executionId, step.actionId)
                when (surface) {
                    ComputerSurface.WEB -> WebSurface(detail)
                    ComputerSurface.TERMINAL -> TerminalSurface(detail)
                    ComputerSurface.EDITOR -> EditorSurface(detail, snapshots)
                    ComputerSurface.TOOL -> ToolSurface(detail)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = index > 0, onClick = { onPin(timeline.steps[index - 1].id) }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.activity_previous))
            }
            IconButton(enabled = index < timeline.steps.lastIndex, onClick = { onPin(timeline.steps[index + 1].id) }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = stringResource(R.string.activity_next))
            }
            Text("${index + 1} / ${timeline.steps.size}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            if (timeline.current != null) {
                TextButton(enabled = pinned, onClick = { onPin(null) }) {
                    Text(stringResource(R.string.activity_computer_live), color = if (pinned) AiriTheme.onSurfaceVariant else AiriLive)
                }
            }
        }
        if (timeline.steps.size > 1) {
            Slider(
                value = index.coerceAtLeast(0).toFloat(),
                onValueChange = { onPin(timeline.steps[it.roundToInt()].id) },
                valueRange = 0f..timeline.steps.lastIndex.toFloat(),
                steps = (timeline.steps.size - 2).coerceAtLeast(0),
                modifier = Modifier.testTag("airi-computer-rail"),
            )
        }
        // The calls around the one on screen, one tap away.
        val from = (index - 1).coerceAtMost(timeline.steps.size - 3).coerceAtLeast(0)
        timeline.steps.drop(from).take(3).forEach { call -> CallRow(executionId, call, call.id == step.id) { onPin(call.id) } }
        SteerBox(executionId, running = timeline.current != null)
    }
}

@Composable
private fun CallRow(executionId: String, step: ActivityStep, shown: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).clip(AIRIShapes.md)
            .background(if (shown) traceColors().frame else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { selected = shown }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(kindIconFor(step.kind), contentDescription = null, tint = kindColor(step.kind), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            LiveStepStore.get(executionId, step.actionId)?.label ?: stepLabel(step),
            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(stringResource(stateText(step.state)), style = MaterialTheme.typography.labelSmall, color = stateColor(step.state))
    }
}

@Composable
private fun StepFrame(executionId: String, actionId: String?) {
    val revision by ScreenCaptureService.stepFrames.revision.collectAsStateWithLifecycle()
    val frame = remember(revision, executionId, actionId) { ScreenCaptureService.stepFrames.get(executionId, actionId) }
        ?: return
    val image = frame.image
    if (image == null) {
        Note(R.string.computer_use_frame_hidden)
    } else {
        Image(
            bitmap = image.asImageBitmap(),
            contentDescription = stringResource(R.string.computer_use_frame_description),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().height(220.dp).padding(bottom = 8.dp),
        )
    }
}

@Composable
private fun WebSurface(detail: LiveStepDetail?) {
    val context = LocalContext.current
    val inputs = detail?.inputs.orEmpty().filterKeys { it != LiveStepStore.AGENT_KEY }
    val output = detail?.output.orEmpty()
    val links = remember(detail) { (listOfNotNull(inputs["url"]) + extractLinks(output)).distinct() }
    var preview by rememberSaveable { mutableStateOf<String?>(null) }

    (inputs["url"] ?: inputs["query"])?.let { address ->
        Row(
            Modifier.fillMaxWidth().clip(AIRIShapes.md).background(AiriTheme.onSurface.copy(alpha = 0.08f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if ("url" in inputs) Icons.Outlined.Language else Icons.Outlined.Search,
                contentDescription = null, tint = AiriKindWeb, modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                address,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val shown = preview
    if (shown != null) {
        TextButton(onClick = { preview = null }) { Text(stringResource(R.string.computer_close_preview)) }
        Note(R.string.computer_preview_note)
        ComputerPageView(shown, Modifier.fillMaxWidth().height(360.dp).clip(AIRIShapes.md))
        return
    }
    links.forEach { url ->
        Column(Modifier.fillMaxWidth().padding(top = 8.dp).border(1.dp, traceColors().frame, AIRIShapes.md).padding(10.dp)) {
            Text(hostOf(url), style = MaterialTheme.typography.labelLarge)
            Text(
                url,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                color = AiriTheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Row {
                if (previewableUrl(url) != null) {
                    TextButton(onClick = { preview = url }) { Text(stringResource(R.string.computer_preview_here)) }
                }
                TextButton(onClick = { openInBrowser(context, url) }) { Text(stringResource(R.string.computer_open_browser)) }
            }
        }
    }
    if (output.isNotBlank()) {
        CodeBlock(output, stringResource(R.string.computer_what_agent_read))
    } else if (inputs.isEmpty()) {
        Note(R.string.activity_computer_empty)
    }
}

@Composable
private fun TerminalSurface(detail: LiveStepDetail?) {
    val command = detail?.inputs?.get("command").orEmpty()
    val output = detail?.output.orEmpty()
    if (command.isBlank() && output.isBlank()) {
        Note(R.string.activity_computer_empty)
        return
    }
    val text = buildString {
        if (command.isNotBlank()) appendLine("$ $command")
        append(output)
    }.trimEnd()
    CodeBlock(text, stringResource(R.string.computer_terminal))
}

@Composable
private fun EditorSurface(detail: LiveStepDetail?, snapshots: List<AgentFileHistory.Snapshot>) {
    val name = fileNameOf(detail)
    val after = detail?.after
    if (after == null) {
        ToolSurface(detail)
        return
    }
    // The snapshot holds the whole write; the step detail is cut at a few thousand characters.
    val full = remember(snapshots, name, after) {
        snapshots.lastOrNull { it.fileName == name && it.after.startsWith(after) }
    }
    FileContents(
        name = name.orEmpty(),
        before = full?.let { it.before.orEmpty() } ?: detail.before.orEmpty(),
        after = full?.after ?: after,
        cut = full == null && after.length >= LiveStepStore.MAX_CHARS,
    )
}

/** Diff, original and new content of one file, with its added and removed line counts. */
@Composable
private fun FileContents(name: String, before: String, after: String, cut: Boolean) {
    val context = LocalContext.current
    var view by rememberSaveable(name) { mutableStateOf(0) }
    val diff = remember(before, after) { LineDiff.view(before, after) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        LineCounts(diff.added, diff.removed)
        IconButton(onClick = { copyText(context, name, after) }) {
            Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.computer_copy))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(R.string.run_code_diff, R.string.run_code_original, R.string.run_code_content).forEachIndexed { i, label ->
            FilterChip(selected = view == i, onClick = { view = i }, label = { Text(stringResource(label)) })
        }
    }
    Column(Modifier.fillMaxWidth().clip(AIRIShapes.md).background(traceColors().code).padding(8.dp)) {
        when (view) {
            0 -> CodeDiffViewer(diff)
            1 -> if (before.isEmpty()) Note(R.string.run_code_created) else HighlightedCode(before, name)
            else -> HighlightedCode(after, name)
        }
    }
    if (cut) Note(R.string.run_code_diff_truncated)
}

@Composable
private fun ToolSurface(detail: LiveStepDetail?) {
    val inputs = detail?.inputs.orEmpty().filterKeys { it != LiveStepStore.AGENT_KEY }
    val output = detail?.output.orEmpty()
    if (inputs.isEmpty() && output.isEmpty()) {
        Note(R.string.activity_computer_empty)
        return
    }
    inputs.forEach { (name, value) ->
        Text(name, style = MaterialTheme.typography.labelSmall, color = AiriTheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        SelectionContainer {
            Text(value, style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content))
        }
    }
    if (output.isNotBlank()) CodeBlock(output, stringResource(R.string.computer_result))
}

@Composable
private fun CodeBlock(text: String, title: String) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(AIRIShapes.md).background(traceColors().code).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = traceColors().codeText, modifier = Modifier.weight(1f))
            IconButton(onClick = { copyText(context, title, text) }) {
                Icon(Icons.Outlined.ContentCopy, stringResource(R.string.computer_copy), tint = traceColors().codeText)
            }
        }
        SelectionContainer {
            Text(
                text,
                color = traceColors().codeText,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Content),
            )
        }
    }
}

// ── Achievements ─────────────────────────────────────────────────────────────

@Composable
private fun AchievementsPane(
    achievements: Achievements,
    artifacts: List<ArtifactManager.Artifact>,
    onOpenArtifact: ((String) -> Unit)?,
    onShowStep: (String) -> Unit,
) {
    var openFile by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxWidth().fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp)
            .testTag("airi-computer-achievements"),
    ) {
        val file = achievements.files.firstOrNull { it.name == openFile }
        if (file != null) {
            FileDetail(file, onBack = { openFile = null })
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat(R.string.computer_stat_created, "${achievements.createdCount + artifacts.size}", AiriKindFile, Modifier.weight(1f))
            Stat(R.string.computer_stat_edited, "${achievements.editedCount}", AiriKindFile, Modifier.weight(1f))
            Stat(R.string.computer_section_commands, "${achievements.commands.size}", AiriKindCommand, Modifier.weight(1f))
            Stat(R.string.computer_section_sources, "${achievements.linkCount}", AiriKindWeb, Modifier.weight(1f))
        }
        if (achievements.files.isEmpty() && artifacts.isEmpty() && achievements.commands.isEmpty() &&
            achievements.sources.isEmpty() && achievements.problems.isEmpty()
        ) {
            Note(R.string.computer_nothing_yet)
        }
        if (achievements.files.isNotEmpty()) {
            Section(R.string.computer_section_files)
            achievements.files.forEach { work ->
                ItemRow(
                    Icons.Outlined.Description, AiriKindFile, work.name,
                    stringResource(if (work.created) R.string.computer_file_created else R.string.computer_file_edited),
                    trailing = { LineCounts(work.added, work.removed) },
                ) { openFile = work.name }
                // Saved is recorded; running is only claimed when a successful command names the file.
                val ran = achievements.commands.any { it.state == StepState.DONE && work.name in it.command }
                Text(
                    stringResource(if (ran) R.string.computer_badge_ran else R.string.computer_badge_not_run),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ran) traceSuccessColor() else traceWarningColor(),
                    modifier = Modifier.padding(start = 42.dp),
                )
                if (work.name.endsWith(".py")) {
                    // Content of exactly the cap was cut by the step store; checking it would mislead.
                    if (work.current.length != LiveStepStore.MAX_CHARS) {
                        val checked = remember(work.current) { PythonSyntaxChecker.check(work.current) }
                        val issue = (checked as? PythonSyntaxChecker.Result.Failed)?.issues?.firstOrNull()
                        Text(
                            issue?.let { stringResource(R.string.computer_syntax_problem, it.toString()) }
                                ?: stringResource(R.string.computer_syntax_ok),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (issue == null) traceSuccessColor() else traceFailureColor(),
                        )
                    }
                    CodeBlock("python ${work.name}", stringResource(R.string.computer_how_to_run))
                }
            }
        }
        if (artifacts.isNotEmpty()) {
            Section(R.string.computer_section_deliverables)
            artifacts.forEach { artifact ->
                ItemRow(
                    Icons.Outlined.AutoAwesome, AiriKindFile, artifact.name,
                    AgentFileCards.formatSize(artifact.sizeBytes),
                    onClick = onOpenArtifact?.let { open -> { open(artifact.id) } },
                )
            }
        }
        if (achievements.commands.isNotEmpty()) {
            Section(R.string.computer_section_commands)
            achievements.commands.forEach { work ->
                ItemRow(
                    Icons.Outlined.Terminal, AiriKindCommand, work.command.lineSequence().first(),
                    stringResource(stateText(work.state)),
                ) { onShowStep(work.stepId) }
            }
        }
        if (achievements.sources.isNotEmpty()) {
            Section(R.string.computer_section_sources)
            achievements.sources.forEach { work ->
                ItemRow(
                    Icons.Outlined.Language, AiriKindWeb,
                    work.query ?: work.links.firstOrNull()?.let(::hostOf).orEmpty(),
                    work.links.map(::hostOf).distinct().take(3).joinToString(" · "),
                ) { onShowStep(work.stepId) }
            }
        }
        if (achievements.problems.isNotEmpty()) {
            Section(R.string.computer_section_problems)
            achievements.problems.forEach { step ->
                ItemRow(
                    kindIconFor(step.kind), stateColor(step.state), stepLabel(step),
                    step.problem?.let { stringResource(problemText(it)) } ?: stringResource(stateText(step.state)),
                ) { onShowStep(step.id) }
            }
        }
    }
}

/** A produced file: read it, then take it out of the app. */
@Composable
private fun FileDetail(work: FileWork, onBack: () -> Unit) {
    val context = LocalContext.current
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back))
    }
    val card = remember(work) {
        AgentFileCard(work.name, work.current.toByteArray().size.toLong(), AgentFileCard.Kind.TEXT)
    }
    if (AgentFileExporter.resolve(context, card) != null) {
        Row {
            TextButton(onClick = { launch(context, AgentFileExporter.openIntent(context, card)) }) {
                Text(stringResource(R.string.computer_open_with))
            }
            TextButton(onClick = { launch(context, AgentFileExporter.shareIntent(context, card)) }) {
                Text(stringResource(R.string.computer_share))
            }
            TextButton(onClick = {
                val message = when (AgentFileExporter.saveToDownloads(context, card)) {
                    AgentFileExporter.SaveResult.SAVED -> R.string.computer_saved
                    else -> R.string.computer_save_failed
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }) { Text(stringResource(R.string.computer_save_downloads)) }
        }
    }
    FileContents(work.name, work.original, work.current, cut = false)
}

@Composable
private fun Stat(label: Int, value: String, color: Color, modifier: Modifier) {
    Column(
        modifier.clip(AIRIShapes.md).background(color.copy(alpha = 0.12f)).padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = color)
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Section(title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
}

@Composable
private fun ItemRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    trailing: @Composable () -> Unit = {},
    onClick: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 52.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(AIRIShapes.md).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = AiriTheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
    }
}

@Composable
private fun LineCounts(added: Int, removed: Int) {
    Row(Modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("+$added", style = MaterialTheme.typography.labelMedium, color = traceSuccessColor())
        Text("−$removed", style = MaterialTheme.typography.labelMedium, color = traceFailureColor())
    }
}

// ── Steps ────────────────────────────────────────────────────────────────────

/** The run as one thread: a node per step, with the evidence that was actually recorded. */
@Composable
private fun StepsPane(executionId: String, steps: List<ActivityStep>, shownId: String, running: Boolean, onShowStep: (String) -> Unit) {
    val revision by LiveStepStore.revision.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(top = 16.dp)) {
        val segments = branchSteps(steps) { LiveStepStore.get(executionId, it.actionId)?.inputs?.get(LiveStepStore.AGENT_KEY) }
        segments.forEach { segment ->
        segment.agent?.let { agent ->
            Text(
                stringResource(R.string.computer_branch, agent),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(start = 24.dp, bottom = 8.dp),
            )
        }
        segment.steps.forEachIndexed { index, step ->
            val detail = remember(revision, step.actionId) { LiveStepStore.get(executionId, step.actionId) }
            val subject = detail?.let { it.inputs["query"] ?: it.inputs["command"] ?: it.inputs["url"] ?: fileNameOf(it) }
            val color = when (step.state) {
                StepState.FAILED -> traceFailureColor()
                StepState.WAITING -> traceWarningColor()
                StepState.RUNNING -> AiriLive
                else -> kindColor(step.kind)
            }
            Row(
                Modifier.fillMaxWidth().padding(start = if (segment.agent != null) 24.dp else 0.dp).height(IntrinsicSize.Min)
                    .clickable(role = Role.Button) { onShowStep(step.id) },
            ) {
                Column(Modifier.width(20.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.padding(top = 4.dp).size(14.dp).clip(CircleShape)
                            .background(if (step.id == shownId) color else Color.Transparent)
                            .border(3.dp, color, CircleShape),
                    )
                    if (index < segment.steps.lastIndex) {
                        Box(Modifier.width(2.dp).weight(1f).background(traceColors().frame))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(bottom = 16.dp)) {
                    Text(
                        detail?.label ?: stepLabel(step),
                        style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                    )
                    Text(
                        listOfNotNull(
                            stringResource(stateText(step.state)),
                            step.durationMs?.takeIf { it >= 1_000L }?.let { DateUtils.formatElapsedTime(it / 1_000L) },
                            subject?.lineSequence()?.first(),
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = AiriTheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    val written = detail?.after
                    if (step.state == StepState.DONE && written != null) {
                        Text(
                            stringResource(R.string.computer_proof_saved, written.lines().size),
                            style = MaterialTheme.typography.labelSmall,
                            color = AiriTheme.onSurfaceVariant,
                        )
                    }
                    // What the call is producing: the end of its output, or the start of what it wrote.
                    val preview = detail?.output?.takeIf(String::isNotBlank)?.trimEnd()?.lines()?.takeLast(3)
                        ?: written?.lines()?.take(3)
                    if (preview != null && (step.id == shownId || step.state != StepState.DONE)) {
                        Text(
                            preview.joinToString("\n"),
                            color = traceColors().codeText,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Content),
                            maxLines = 3, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clip(AIRIShapes.md)
                                .background(traceColors().code).padding(8.dp),
                        )
                    }
                }
            }
        }
    }
        }
        SteerBox(executionId, running)
    }
}

private val FINISHED_TASKS = setOf(DurableTaskStatus.COMPLETED, DurableTaskStatus.FAILED, DurableTaskStatus.CANCELLED)

@Composable
private fun hasTasks(): Boolean {
    val source = remember {
        runCatching { ServiceLocator.durableTaskManager.tasks }.getOrElse { MutableStateFlow(emptyList()) }
    }
    val tasks by source.collectAsStateWithLifecycle()
    return tasks.isNotEmpty()
}

// ── Guidance and background tasks ────────────────────────────────────────────

@Composable
private fun SteerBox(executionId: String, running: Boolean) {
    val pending by RunControl.pending.collectAsStateWithLifecycle()
    val waiting = pending[executionId].orEmpty()
    var text by rememberSaveable(executionId) { mutableStateOf("") }
    if (running) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(stringResource(R.string.computer_steer_hint)) },
                maxLines = 2,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                enabled = text.isNotBlank(),
                onClick = { RunControl.steer(executionId, text); text = "" },
            ) { Text(stringResource(R.string.computer_steer_send)) }
        }
        if (waiting.isNotEmpty()) Note(R.string.computer_steer_waiting)
    } else if (waiting.isNotEmpty()) {
        // The run ended before reading it: say so and let the person send it.
        Note(R.string.computer_steer_missed)
        TextButton(onClick = {
            val message = RunControl.drain(executionId).joinToString("\n")
            RunControl.followUps.tryEmit(message)
        }) { Text(stringResource(R.string.computer_steer_resend)) }
    }
}

@Composable
private fun TasksPane() {
    val manager = remember { runCatching { ServiceLocator.durableTaskManager }.getOrNull() }
    val source = remember(manager) { manager?.tasks ?: MutableStateFlow(emptyList()) }
    val tasks by source.collectAsStateWithLifecycle()
    val finished = setOf(DurableTaskStatus.COMPLETED, DurableTaskStatus.FAILED, DurableTaskStatus.CANCELLED)
    // Unfinished first, so a stuck task is easy to find and cancel.
    val shown = tasks.sortedBy { it.status in finished }.take(50)
    Column(Modifier.fillMaxWidth().fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (shown.isEmpty()) Note(R.string.computer_tasks_empty)
        shown.forEach { task ->
            ItemRow(
                Icons.Outlined.TaskAlt,
                if (task.status == DurableTaskStatus.FAILED) traceFailureColor() else AiriKindCommand,
                task.title,
                task.status.name.lowercase().replace('_', ' '),
                trailing = {
                    if (task.status !in finished) {
                        TextButton(onClick = { manager?.cancel(task.id) }) {
                            Text(stringResource(R.string.computer_task_cancel))
                        }
                    }
                },
                onClick = null,
            )
        }
    }
}

// ── Shared ───────────────────────────────────────────────────────────────────

@Composable
private fun Note(text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = AiriTheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

@Composable
private fun kindColor(kind: StepKind): Color = when (kind) {
    StepKind.SEARCH, StepKind.CONNECTOR -> AiriKindWeb
    StepKind.FILE_READ, StepKind.FILE_WRITE -> AiriKindFile
    StepKind.COMMAND -> AiriKindCommand
    StepKind.MEMORY -> AiriKindMemory
    StepKind.TOOL, StepKind.INTERFACE, StepKind.PLAN_STEP -> AiriTheme.onSurfaceVariant
}

@Composable
private fun stateColor(state: StepState): Color = when (state) {
    StepState.FAILED -> traceFailureColor()
    StepState.WAITING -> traceWarningColor()
    else -> AiriTheme.onSurfaceVariant
}

private fun kindIconFor(kind: StepKind): ImageVector = when (kind) {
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

private fun hostOf(url: String): String =
    runCatching { java.net.URI(url).host }.getOrNull()?.removePrefix("www.") ?: url.take(60)

/** The tap on a visible address is the person's own choice to leave AIRI. */
private fun openInBrowser(context: Context, url: String) {
    val request = BrowserUserTakeoverCoordinator.request(url, "")
    if (request == null ||
        BrowserUserTakeoverCoordinator.confirm(context, request.id) != BrowserUserTakeoverCoordinator.ConfirmResult.OPENED
    ) {
        Toast.makeText(context, R.string.computer_open_failed, Toast.LENGTH_SHORT).show()
    }
}

private fun copyText(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    launch(context, Intent.createChooser(send, null))
}

private fun launch(context: Context, intent: Intent?) {
    if (intent == null || runCatching { context.startActivity(intent) }.isFailure) {
        Toast.makeText(context, R.string.computer_open_failed, Toast.LENGTH_SHORT).show()
    }
}
