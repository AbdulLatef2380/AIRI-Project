package com.airi.assistant.ui.generative

import com.airi.assistant.ui.theme.SemanticError
import com.airi.assistant.ui.theme.CosmicAccentAlt
import com.airi.assistant.core.LiveStepStore
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.material3.CircularProgressIndicator
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.execution.ExecutionMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.components.UnifiedAttachmentItemCard
import com.airi.assistant.ui.components.genUiMediaAttachmentPresentation
import com.airi.assistant.ui.components.AttachmentPreviewData
import com.airi.assistant.workspace.ArtifactManager

@Composable
fun GenerativeUiValidationFailure(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = AiriTheme.error.copy(alpha = 0.10f),
        shape = AIRIShapes.md,
    ) {
        Text(
            text = stringResource(R.string.generative_ui_validation_failed),
            color = AiriTheme.error,
            fontSize = 12.sp,
            modifier = Modifier.padding(10.dp),
        )
    }
}

@Composable
fun GenerativeUiRenderer(
    compiled: CompiledGenerativeUi,
    modifier: Modifier = Modifier,
    onAction: (GenerativeUiAction) -> Unit = {},
    onLocalAction: (GenerativeUiAction) -> Unit = {},
    sourceExecutionId: String? = null,
    sourceMessageId: String? = null,
    sourceTaskId: String? = null,
    sourceRunId: String? = null,
    stateStore: GenerativeUiStateStore? = null,
    layoutDecision: GenerativeUiLayoutDecision? = null,
    artifactProjectId: String = "",
    artifactManager: ArtifactManager? = null,
    onOpenArtifact: (String) -> Unit = {},
    artifactReferences: List<GenUiArtifactReference> = emptyList(),
    allowExpand: Boolean = true,
    /** False for a streaming draft: local ticks and tabs work, nothing can be sent yet. */
    interactive: Boolean = true,
    /** Only for hosts with a bounded height (the expanded dialog): a chat row has none. */
    scrollable: Boolean = false,
) {
    val effectiveStateStore = stateStore ?: remember { GenerativeUiStateStore() }
    val actionVersion by effectiveStateStore.actionVersion.collectAsState()
    @Suppress("UNUSED_VARIABLE")
    val observedActionVersion = actionVersion
    val document = compiled.document
    val accessibleResponseLabel = document.title ?: stringResource(R.string.generative_ui_accessible_response)
    var pendingAction by remember(compiled) { mutableStateOf<GenerativeUiAction?>(null) }
    var expanded by remember(compiled) { mutableStateOf(false) }
    var showSource by remember(compiled) { mutableStateOf(false) }
    val hasInteractiveContent = document.blocks.any { block ->
        block is GenerativeUiBlock.Actions || block is GenerativeUiBlock.Form ||
            block is GenerativeUiBlock.Approval || block is GenerativeUiBlock.Rating ||
            block is GenerativeUiBlock.Cards && block.items.any { it.actionId != null }
    }
    val requestAction: (GenerativeUiAction) -> Unit = { if (interactive) pendingAction = it }
    // Recorded in the redacted run trace: which control was used, never what was typed.
    val logLocal: (String) -> Unit = { id ->
        onLocalAction(
            GenerativeUiAction(
                id = id,
                sourceExecutionId = sourceExecutionId,
                sourceMessageId = sourceMessageId,
                sourceTaskId = sourceTaskId,
                sourceRunId = sourceRunId,
            ),
        )
    }
    pendingAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text(stringResource(R.string.generative_ui_action_preview_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.generative_ui_action_preview_notice), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                    Text(action.prompt, color = AiriTheme.onBackground, fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingAction = null
                    effectiveStateStore.setActionPhase(action.sourceMessageId, action.id, GenerativeUiStateStore.ActionPhase.STAGED)
                    onAction(action)
                }) { Text(stringResource(R.string.generative_ui_action_preview_use)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) {
                    Text(stringResource(R.string.generative_ui_action_preview_cancel))
                }
            },
        )
    }
    if (expanded && allowExpand) {
        Dialog(
            onDismissRequest = { expanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                shape = AIRIShapes.lg,
                color = AiriTheme.background,
            ) {
                GenerativeUiRenderer(
                    compiled = compiled,
                    modifier = Modifier.fillMaxWidth(),
                    onAction = onAction,
                    onLocalAction = onLocalAction,
                    sourceExecutionId = sourceExecutionId,
                    sourceMessageId = sourceMessageId,
                    sourceTaskId = sourceTaskId,
                    sourceRunId = sourceRunId,
                    stateStore = effectiveStateStore,
                    layoutDecision = layoutDecision?.copy(mode = GenerativeUiLayoutMode.EXPANDED),
                    artifactProjectId = artifactProjectId,
                    artifactManager = artifactManager,
                    onOpenArtifact = onOpenArtifact,
                    artifactReferences = artifactReferences,
                    allowExpand = false,
                    interactive = interactive,
                    scrollable = true,
                )
            }
        }
    }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .animateContentSize(),
        shape = AIRIShapes.lg,
        colors = CardDefaults.cardColors(containerColor = AiriTheme.surfaceVariant.copy(alpha = 0.40f)),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val breakpoint = when {
                maxWidth < 400.dp -> "compact"
                maxWidth < 600.dp -> "medium"
                else -> "expanded"
            }
            val layoutDescription = stringResource(
                R.string.generative_ui_accessible_response_layout,
                accessibleResponseLabel,
                breakpoint,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = layoutDescription },
            ) {
            Column(
                modifier = Modifier
                    .widthIn(max = if (layoutDecision?.mode == GenerativeUiLayoutMode.WORKSPACE) 1200.dp else 840.dp)
                    .padding(if (layoutDecision?.mode == GenerativeUiLayoutMode.INLINE) 8.dp else 12.dp)
                    .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            key(actionVersion) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Verification and correlation ids are one tap away instead of on every card.
                TextButton(onClick = {
                    showSource = !showSource
                    if (showSource && interactive) logLocal("source_opened")
                }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(stringResource(R.string.generative_ui_source_button), fontSize = 12.sp)
                }
                if (allowExpand) {
                    TextButton(onClick = { expanded = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text(stringResource(R.string.generative_ui_open_expanded), fontSize = 12.sp)
                    }
                }
            }
            if (showSource) {
                Text(
                    text = stringResource(
                        if (hasInteractiveContent) R.string.generative_ui_interactive_verified
                        else R.string.generative_ui_static_verified,
                    ),
                    color = AiriTheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(R.string.generative_ui_source, sourceTaskId.orEmpty(), sourceRunId.orEmpty(), sourceExecutionId.orEmpty()),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
                SourcePanel(
                    blocks = document.blocks,
                    executionId = sourceExecutionId.orEmpty(),
                    // Without a message there is nothing to regenerate from (the run replay).
                    onRegenerate = if (interactive && !sourceMessageId.isNullOrBlank()) { block ->
                        requestAction(
                            GenerativeUiRegenerate.action(block, document.version).copy(
                                sourceExecutionId = sourceExecutionId,
                                sourceMessageId = sourceMessageId,
                                sourceTaskId = sourceTaskId,
                                sourceRunId = sourceRunId,
                            ),
                        )
                    } else null,
                )
            }
            document.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
            document.description?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 13.sp) }
            GenerativeUiRows.group(document.blocks).forEach { row ->
              if (row.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { stat -> Box(Modifier.weight(1f)) { StatBlock(stat as GenerativeUiBlock.Stat) } }
                }
              } else {
                val block = row.single()
                // The closed catalog is also checked at the final rendering boundary.
                // A future/unknown block cannot silently become an arbitrary Compose node.
                // A draft never draws an approval card: only the finished, repaired message may.
                val hidden = !interactive && block is GenerativeUiBlock.Approval
                if (!hidden && GenerativeUiComponentCatalog.find(block) != null) when (block) {
                    is GenerativeUiBlock.Stat -> StatBlock(block)
                    is GenerativeUiBlock.BarChart -> BarChartBlock(block, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.LineChart -> LineChartBlock(block, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.PieChart -> PieChartBlock(block)
                    is GenerativeUiBlock.Image -> ImageBlock(block)
                    is GenerativeUiBlock.Cards -> CardsBlock(block, requestAction, sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, document.version, effectiveStateStore)
                    is GenerativeUiBlock.Tabs -> TabsBlock(block, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.Timeline -> TimelineBlock(block)
                    is GenerativeUiBlock.Diagram -> DiagramBlock(block, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.Form -> FormBlock(block, requestAction, sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, document.version, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.Actions -> ActionsBlock(block, requestAction, if (interactive) onLocalAction else { _ -> }, sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, document.version, effectiveStateStore)
                    is GenerativeUiBlock.Route -> RouteBlock(block)
                    is GenerativeUiBlock.Table -> TableBlock(block)
                    is GenerativeUiBlock.Checklist -> ChecklistBlock(block, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.Rating -> RatingBlock(block, requestAction, sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, document.version, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.Approval -> ApprovalBlock(block, requestAction, sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, document.version, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.DiffViewer -> ArtifactDiffBlock(block, artifactManager, artifactProjectId, onOpenArtifact)
                    is GenerativeUiBlock.DataWorkspace -> ArtifactDataBlock(block, artifactManager, artifactProjectId, onOpenArtifact)
                    is GenerativeUiBlock.Badges -> BadgesBlock(block)
                    is GenerativeUiBlock.LinkCard -> LinkCardBlock(block)
                    is GenerativeUiBlock.Columns -> ColumnsBlock(block)
                    is GenerativeUiBlock.Calculator -> CalculatorBlock(block, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore) { if (interactive) logLocal("calculator_${block.id}") }
                    is GenerativeUiBlock.Sandbox -> SandboxBlock(block, runnable = interactive) { logLocal("sandbox_run_${block.id}") }
                }
              }
            }
            if (!interactive && hasInteractiveContent) {
                Text(stringResource(R.string.generative_ui_draft_notice), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            }
            if (artifactReferences.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.generative_ui_artifacts),
                    color = AiriTheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                )
                artifactReferences.forEach { reference ->
                    TextButton(onClick = { onOpenArtifact(reference.artifactId) }) {
                        Text(stringResource(R.string.generative_ui_open_artifact, reference.artifactId), fontSize = 12.sp)
                    }
                }
            }
            }
            }
        }
    }
}
}

@Composable
private fun ApprovalBlock(
    block: GenerativeUiBlock.Approval,
    onAction: (GenerativeUiAction) -> Unit,
    executionId: String?,
    messageId: String?,
    taskId: String?,
    runId: String?,
    schemaVersion: Int,
    stateKey: String,
    stateStore: GenerativeUiStateStore,
) {
    val current = stateStore.approvalPhase(stateKey, block.approvalId) ?: block.phase
    var noteDialogVisible by remember(block.approvalId) { mutableStateOf(false) }
    var denialNote by rememberSaveable(block.approvalId) { mutableStateOf("") }
    val terminal = current in setOf(
        ApprovalPhase.APPROVED,
        ApprovalPhase.DENIED,
        ApprovalPhase.COMPLETED,
        ApprovalPhase.FAILED,
        ApprovalPhase.EXPIRED,
        ApprovalPhase.CANCELLED,
    )
    // The phase is recorded by the approval authority after the preview is confirmed;
    // setting it here would lock the card even when the person cancels the preview.
    fun submit(actionId: String, phase: ApprovalPhase, note: String = "") {
        if (terminal) return
        val fields = buildMap {
            put("approvalId", block.approvalId)
            put("phase", phase.name)
            if (note.isNotBlank()) put("note", note.trim().take(480))
        }
        onAction(GenerativeUiAction(actionId, fields, executionId, messageId, taskId, runId, schemaVersion = schemaVersion))
    }
    if (noteDialogVisible) {
        AlertDialog(
            onDismissRequest = { noteDialogVisible = false },
            title = { Text(stringResource(R.string.run_approval_note_title)) },
            text = {
                OutlinedTextField(
                    value = denialNote,
                    onValueChange = { denialNote = it.take(480) },
                    label = { Text(stringResource(R.string.run_approval_note_label)) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = denialNote.isNotBlank(),
                    onClick = {
                        noteDialogVisible = false
                        submit(block.denyWithNoteActionId, ApprovalPhase.DENIED, denialNote)
                    },
                ) { Text(stringResource(R.string.run_approval_deny)) }
            },
            dismissButton = {
                TextButton(onClick = { noteDialogVisible = false }) { Text(stringResource(R.string.generative_ui_action_preview_cancel)) }
            },
        )
    }
    Card(colors = CardDefaults.cardColors(containerColor = AiriTheme.surface.copy(alpha = 0.72f)), shape = AIRIShapes.md) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.run_approval_title), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold)
            Text("${block.actionId} · ${current.name}", color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            Text(stringResource(R.string.run_approval_countdown, (((block.expiresAt - System.currentTimeMillis()).coerceAtLeast(0L)) / 1000L).toInt()), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(enabled = !terminal, onClick = { submit(block.approveActionId, ApprovalPhase.APPROVED) }) { Text(stringResource(R.string.run_approval_allow_once)) }
                TextButton(enabled = !terminal, onClick = { submit(block.denyActionId, ApprovalPhase.DENIED) }) { Text(stringResource(R.string.run_approval_deny), color = SemanticError) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(enabled = !terminal, onClick = { noteDialogVisible = true }) { Text(stringResource(R.string.run_approval_deny_with_note)) }
                TextButton(enabled = !terminal, onClick = { submit(block.alternativeActionId, ApprovalPhase.RESUMING) }) { Text(stringResource(R.string.run_approval_alternative)) }
            }
        }
    }
}

/** Canvas draws in physical coordinates; mirror it so charts read right-to-left in RTL locales. */
private fun DrawScope.mirrorIfRtl(content: DrawScope.() -> Unit) {
    if (layoutDirection == LayoutDirection.Rtl) {
        scale(scaleX = -1f, scaleY = 1f, pivot = center) { content() }
    } else {
        content()
    }
}

@Composable
private fun StatBlock(block: GenerativeUiBlock.Stat) {
    Card(modifier = Modifier.fillMaxWidth().semantics { contentDescription = listOfNotNull(block.title, block.value, block.delta, block.supportingText).joinToString(", ") }, colors = CardDefaults.cardColors(containerColor = AiriTheme.surface.copy(alpha = 0.72f)), shape = AIRIShapes.md) {
        Column(Modifier.padding(12.dp)) {
            block.title?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp) }
            Text(block.value, color = toneColor(block.tone, AiriTheme.onBackground), fontWeight = FontWeight.Bold, fontSize = 27.sp)
            block.delta?.let { Text(it, color = toneColor(block.tone, AiriTheme.onSurfaceVariant), fontWeight = FontWeight.SemiBold, fontSize = 12.sp) }
            block.supportingText?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp) }
        }
    }
}

/** Behind the Source button: where each figure was seen, and a way to ask for one block again. */
@Composable
private fun SourcePanel(blocks: List<GenerativeUiBlock>, executionId: String, onRegenerate: ((GenerativeUiBlock) -> Unit)?) {
    val revision by LiveStepStore.revision.collectAsState()
    val steps = remember(executionId, revision) { LiveStepStore.steps(executionId) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            if (block is GenerativeUiBlock.Approval) return@forEach
            val numbers = remember(block) { GenerativeUiEvidence.numbers(block) }
            val matches = remember(numbers, steps) { GenerativeUiEvidence.find(numbers, steps) }
            val name = block.title ?: GenerativeUiComponentCatalog.find(block)?.id?.wireId.orEmpty()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(name, color = AiriTheme.onBackground, fontWeight = FontWeight.Medium, fontSize = 12.sp, modifier = Modifier.weight(1f))
                onRegenerate?.let { regenerate ->
                    TextButton(onClick = { regenerate(block) }) { Text(stringResource(R.string.generative_ui_regenerate_block), fontSize = 12.sp) }
                }
            }
            matches.forEach { match ->
                Text(
                    text = stringResource(R.string.generative_ui_evidence_found, match.number, match.subject ?: match.step),
                    color = AiriTheme.onSurfaceVariant, fontSize = 12.sp,
                )
                Text(match.excerpt, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            }
            val missing = numbers - matches.map { it.number }.toSet()
            if (missing.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.generative_ui_evidence_missing, missing.joinToString("، ")),
                    color = AiriTheme.onSurfaceVariant, fontSize = 12.sp,
                )
            }
        }
    }
}

/** Colour carries no meaning alone: every toned value also has its own text. */
@Composable
private fun toneColor(tone: Tone, neutral: Color): Color = when (tone) {
    Tone.POSITIVE -> Color(0xFF2E9E62)
    Tone.NEGATIVE -> AiriTheme.error
    Tone.WARNING -> Color(0xFFC98A0B)
    Tone.NEUTRAL -> neutral
}

@Composable
private fun BadgesBlock(block: GenerativeUiBlock.Badges) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            block.items.forEach { item ->
                val color = toneColor(item.tone, AiriTheme.onSurfaceVariant)
                Surface(color = color.copy(alpha = 0.14f), shape = CircleShape) {
                    Text(item.label, color = color, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun LinkCardBlock(block: GenerativeUiBlock.LinkCard) {
    val uriHandler = LocalUriHandler.current
    val browserContext = androidx.compose.ui.platform.LocalContext.current
    val host = remember(block.url) { GenerativeUiImageSourcePolicy.displayHost(block.url) } ?: return
    Card(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { openLink(browserContext, uriHandler, block.url) },
        colors = CardDefaults.cardColors(containerColor = AiriTheme.surface.copy(alpha = 0.72f)),
        shape = AIRIShapes.md,
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            // A letter from the host stands in for a logo, so drawing the card contacts no one.
            Box(Modifier.size(36.dp).background(AiriTheme.primary.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                Text(host.removePrefix("www.").take(1).uppercase(), color = AiriTheme.primary, fontWeight = FontWeight.Bold)
            }
            Column {
                Text(block.label, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                block.description?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp) }
                // The real destination is always visible, whatever the label says.
                Text(host, color = AiriTheme.primary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ColumnsBlock(block: GenerativeUiBlock.Columns) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            block.items.forEach { item ->
                Card(colors = CardDefaults.cardColors(containerColor = AiriTheme.surface.copy(alpha = 0.72f)), shape = AIRIShapes.md) {
                    Column(Modifier.width(160.dp).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.title, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        item.value?.let { Text(it, color = toneColor(item.tone, AiriTheme.onBackground), fontWeight = FontWeight.Bold, fontSize = 20.sp) }
                        item.points.forEach { Text("• $it", color = AiriTheme.onSurfaceVariant, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalculatorBlock(block: GenerativeUiBlock.Calculator, stateKey: String, store: GenerativeUiStateStore, onAdjusted: () -> Unit) {
    var stored by remember(stateKey) { mutableStateOf(store.state(stateKey).formValues) }
    val inputs = remember(block, stored) { GenerativeUiCalculator.inputValues(block, stored) }
    val outputs = remember(block, inputs) { GenerativeUiCalculator.outputs(block, inputs) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        block.inputs.forEach { input ->
            val value = inputs.getValue(input.id)
            // Show as many decimals as the step has, so whole-number sliders read as whole numbers.
            val decimals = input.step?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().scale().coerceIn(0, 6) } ?: 2
            val shown = listOfNotNull(GenerativeUiCalculator.format(value, decimals), input.unit).joinToString(" ")
            Text("${input.label}: $shown", color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            Slider(
                value = value.toFloat(),
                onValueChange = { raw ->
                    val next = stored + (input.id to GenerativeUiCalculator.snap(input, raw.toDouble()).toString())
                    stored = next
                    store.update(stateKey) { it.copy(formValues = next) }
                },
                onValueChangeFinished = onAdjusted,
                valueRange = input.min.toFloat()..input.max.toFloat(),
                modifier = Modifier.semantics { contentDescription = "${input.label}: $shown" },
            )
        }
        block.outputs.forEach { output ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(output.label, color = AiriTheme.onSurfaceVariant, fontSize = 13.sp)
                Text(
                    listOfNotNull(GenerativeUiCalculator.format(outputs[output.id], output.decimals), output.unit).joinToString(" "),
                    color = AiriTheme.onBackground, fontWeight = FontWeight.Bold, fontSize = 17.sp,
                )
            }
        }
        block.chart?.let { chart ->
            val series = remember(block, inputs) { GenerativeUiCalculator.series(block, inputs) }
            val present = series.filterNotNull()
            val low = present.minOrNull() ?: return@let
            val high = present.maxOrNull() ?: return@let
            val x = block.inputs.first { it.id == chart.x }
            val y = block.outputs.first { it.id == chart.y }
            val line = AiriTheme.primary
            val range = "${GenerativeUiCalculator.format(low, y.decimals)} – ${GenerativeUiCalculator.format(high, y.decimals)}"
            Text("${y.label} / ${x.label} · $range", color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "${y.label}: $range" }) {
                fun point(index: Int, value: Double) = Offset(
                    size.width * index / (series.size - 1),
                    if (high == low) size.height / 2 else (size.height * (1 - (value - low) / (high - low))).toFloat(),
                )
                for (index in 1 until series.size) {
                    val from = series[index - 1] ?: continue
                    val to = series[index] ?: continue
                    drawLine(line, point(index - 1, from), point(index, to), strokeWidth = 4f)
                }
                val at = ((inputs.getValue(x.id) - x.min) / (x.max - x.min)).toFloat() * size.width
                drawLine(line.copy(alpha = 0.35f), Offset(at, 0f), Offset(at, size.height), strokeWidth = 2f)
            }
        }
    }
}

/** Model-written code: never started by itself, never given the network, files or an app object. */
@Composable
private fun SandboxBlock(block: GenerativeUiBlock.Sandbox, runnable: Boolean, onRun: () -> Unit) {
    var running by remember(block.html) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        if (running) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(360.dp),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.blockNetworkLoads = true
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.setGeolocationEnabled(false)
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                                if (request.url.scheme == "data") null
                                else WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }
                        loadDataWithBaseURL(null, GenerativeUiSandbox.document(block.html), "text/html", "utf-8", null)
                    }
                },
                onRelease = { it.destroy() },
            )
            TextButton(onClick = { running = false }) { Text(stringResource(R.string.generative_ui_sandbox_stop)) }
        } else {
            OutlinedButton(onClick = { running = true; onRun() }, enabled = runnable, modifier = Modifier.fillMaxWidth(), shape = AIRIShapes.md) {
                Text(stringResource(R.string.generative_ui_sandbox_run))
            }
            Text(stringResource(R.string.generative_ui_sandbox_notice), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}

/** An image asked for by phrase. Nothing is sent until the person taps. */
@Composable
private fun QueriedImageBlock(block: GenerativeUiBlock.Image, query: String) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val browserContext = androidx.compose.ui.platform.LocalContext.current
    val localOnly = remember {
        // Unknown mode counts as local only.
        runCatching { ServiceLocator.execModePrefs.effectiveMode == ExecutionMode.LOCAL_ONLY }.getOrDefault(true)
    }
    var approved by rememberSaveable(query) { mutableStateOf(false) }
    val result by produceState<Result<FoundImage?>?>(null, query, approved) {
        // Read again: the mode may have changed since the card was drawn.
        val stillAllowed = runCatching { ServiceLocator.execModePrefs.effectiveMode != ExecutionMode.LOCAL_ONLY }.getOrDefault(false)
        if (approved && !localOnly && stillAllowed) value = runCatching { withContext(Dispatchers.IO) { GenerativeUiImageLoader.search(query) } }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        val found = result?.getOrNull()
        when {
            localOnly -> Text(stringResource(R.string.generative_ui_image_local_only), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            !approved -> {
                OutlinedButton(onClick = { approved = true }, modifier = Modifier.fillMaxWidth(), shape = AIRIShapes.md) {
                    Text(stringResource(R.string.generative_ui_image_search, query))
                }
                Text(stringResource(R.string.generative_ui_image_search_notice), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            }
            result == null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            found == null -> Text(stringResource(R.string.generative_ui_image_unavailable), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            else -> {
                UnifiedAttachmentItemCard(
                    item = genUiMediaAttachmentPresentation(
                        id = block.id,
                        displayName = block.title ?: block.alt,
                        mimeType = "image/*",
                        previewData = AttachmentPreviewData.RemoteUrl(found.url),
                    ),
                    imageLoader = GenerativeUiImageLoader.get(context),
                )
                TextButton(onClick = { openLink(browserContext, uriHandler, found.pageUrl) }) {
                    Text(listOf("Wikimedia Commons", found.credit).filter { it.isNotBlank() }.joinToString(" · "), fontSize = 12.sp)
                }
            }
        }
        Text(block.alt, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
    }
}

@Composable
private fun BarChartBlock(block: GenerativeUiBlock.BarChart, stateKey: String, stateStore: GenerativeUiStateStore) {
    val scale = GenerativeUiChartMath.barScale(block.values)
    var selectedIndex by remember(stateKey) { mutableIntStateOf(stateStore.state(stateKey).selectedIndex) }
    val axisColor = AiriTheme.outline.copy(alpha = 0.65f)
    val negativeBarColor = AiriTheme.error
    val positiveBarColor = AiriTheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        block.labels.forEachIndexed { index, label ->
            val value = block.values[index]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .sizeIn(minHeight = 48.dp)
                    .clickable {
                        selectedIndex = index
                        stateStore.update(stateKey) { it.copy(selectedIndex = index) }
                    }
                    .semantics {
                        contentDescription = "$label ${formatNumber(value)}${block.unit.orEmpty()}"
                        role = Role.Button
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Two lines with an ellipsis: a fixed 24 dp box used to cut long labels mid-glyph.
                Text(
                    label,
                    color = if (selectedIndex == index) AiriTheme.onBackground else AiriTheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.width(76.dp),
                )
                Canvas(
                    modifier = Modifier.weight(1f).height(22.dp),
                ) {
                  mirrorIfRtl {
                    val valuePosition = scale.fraction(value)
                    val zeroPosition = size.width * scale.zeroFraction
                    val valuePositionPx = size.width * valuePosition
                    val left = minOf(zeroPosition, valuePositionPx)
                    val width = kotlin.math.abs(valuePositionPx - zeroPosition)
                    if (scale.low < 0f && scale.high > 0f) {
                        drawLine(
                            color = axisColor,
                            start = Offset(zeroPosition, 1f),
                            end = Offset(zeroPosition, size.height - 1f),
                            strokeWidth = 1f,
                        )
                    }
                    drawRoundRect(
                        color = if (value < 0f) negativeBarColor else positiveBarColor,
                        topLeft = Offset(left, 3f),
                        size = androidx.compose.ui.geometry.Size(width.coerceAtLeast(2f), size.height - 6f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f),
                    )
                  }
                }
                Text("${formatNumber(value)}${block.unit.orEmpty()}", color = AiriTheme.onBackground, fontSize = 12.sp)
            }
        }
        if (selectedIndex >= 0) {
            val label = block.labels[selectedIndex]
            Text("$label: ${formatNumber(block.values[selectedIndex])}${block.unit.orEmpty()}", color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}

@Composable
private fun LineChartBlock(block: GenerativeUiBlock.LineChart, stateKey: String, stateStore: GenerativeUiStateStore) {
    var selectedIndex by remember(stateKey) { mutableIntStateOf(stateStore.state(stateKey).selectedIndex) }
    val minValue = block.values.minOrNull() ?: 0f
    val maxValue = block.values.maxOrNull() ?: 1f
    val range = (maxValue - minValue).coerceAtLeast(1f)
    val primaryColor = AiriTheme.primary
    val selectedColor = AiriTheme.onBackground
    val mutedColor = AiriTheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp)
                .semantics {
                    contentDescription = block.labels.mapIndexed { index, label ->
                        "$label ${formatNumber(block.values[index])}${block.unit.orEmpty()}"
                    }.joinToString()
                },
        ) {
          mirrorIfRtl {
            val step = if (block.values.size == 1) size.width else size.width / (block.values.size - 1)
            val points = block.values.mapIndexed { index, value ->
                Offset(index * step, size.height - ((value - minValue) / range) * size.height)
            }
            points.zipWithNext().forEach { (from, to) -> drawLine(primaryColor, from, to, strokeWidth = 5f) }
            points.forEachIndexed { index, point ->
                drawCircle(if (index == selectedIndex) selectedColor else primaryColor, 7f, point)
            }
          }
        }
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            block.labels.forEachIndexed { index, label ->
                Text(
                    label,
                    color = if (index == selectedIndex) selectedColor else mutedColor,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable {
                            selectedIndex = index
                            stateStore.update(stateKey) { it.copy(selectedIndex = index) }
                        }
                        .semantics { contentDescription = "$label ${formatNumber(block.values[index])}${block.unit.orEmpty()}" },
                )
            }
        }
        if (selectedIndex >= 0) {
            Text("${block.labels[selectedIndex]}: ${formatNumber(block.values[selectedIndex])}${block.unit.orEmpty()}", color = mutedColor, fontSize = 12.sp)
        }
    }
}

@Composable
private fun PieChartBlock(block: GenerativeUiBlock.PieChart) {
    val slices = remember(block.values) { GenerativeUiPieMath.slices(block.values) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        Canvas(Modifier.fillMaxWidth().height(150.dp).semantics {
            contentDescription = block.labels.mapIndexed { index, label ->
                "$label ${formatNumber(block.values[index])} (${GenerativeUiNumberFormat.percent(slices.getOrNull(index)?.fraction ?: 0f)})"
            }.joinToString()
        }) {
            // A square viewport keeps the pie circular; the whole canvas width made it an ellipse.
            val diameter = minOf(size.width, size.height)
            val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f)
            slices.forEach { slice ->
                if (slice.sweep > 0f) {
                    drawArc(
                        color = Color(GenerativeUiPalette.argb(slice.index)),
                        startAngle = slice.startAngle,
                        sweepAngle = slice.sweep,
                        useCenter = true,
                        topLeft = topLeft,
                        size = Size(diameter, diameter),
                    )
                }
            }
        }
        block.labels.forEachIndexed { index, label ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).background(Color(GenerativeUiPalette.argb(index)), CircleShape))
                Text(
                    "$label: ${formatNumber(block.values[index])} (${GenerativeUiNumberFormat.percent(slices.getOrNull(index)?.fraction ?: 0f)})",
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun ImageBlock(block: GenerativeUiBlock.Image) {
    block.query?.let {
        QueriedImageBlock(block, it)
        return
    }
    val context = LocalContext.current
    // A remote image tells its host the reader's IP address and when the message was read,
    // so nothing is fetched until the person agrees, and only from a host shown to them.
    val host = remember(block.source) { GenerativeUiImageSourcePolicy.displayHost(block.source) }
    var approved by rememberSaveable(block.source) { mutableStateOf(false) }
    // UnifiedAttachmentItemCard already supplies the canonical image-card chrome. Avoid
    // wrapping it in a second Card with a different background and padding.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        if (host != null && approved) {
            UnifiedAttachmentItemCard(
                item = genUiMediaAttachmentPresentation(
                    id = block.id,
                    displayName = block.title ?: block.alt,
                    mimeType = "image/*",
                    previewData = AttachmentPreviewData.RemoteUrl(block.source),
                ),
                imageLoader = GenerativeUiImageLoader.get(context),
            )
        } else if (host != null) {
            OutlinedButton(onClick = { approved = true }, modifier = Modifier.fillMaxWidth(), shape = AIRIShapes.md) {
                Text(stringResource(R.string.generative_ui_image_load, host))
            }
            Text(stringResource(R.string.generative_ui_image_privacy_notice), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
        } else {
            Text(stringResource(R.string.generative_ui_image_unavailable), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
        }
        Text(block.alt, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
    }
}

@Composable
private fun CardsBlock(block: GenerativeUiBlock.Cards, onAction: (GenerativeUiAction) -> Unit, executionId: String?, messageId: String?, taskId: String?, runId: String?, schemaVersion: Int, stateStore: GenerativeUiStateStore) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        block.items.forEach { item ->
            Card(colors = CardDefaults.cardColors(containerColor = AiriTheme.surface.copy(alpha = 0.72f)), shape = AIRIShapes.md) {
                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                    Text(item.title, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(item.body, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                    item.actionId?.let { actionId ->
                        val phase = stateStore.actionPhase(messageId, actionId)
                        TextButton(enabled = phase?.locksControl != true, onClick = {
                            onAction(GenerativeUiAction(actionId, sourceExecutionId = executionId, sourceMessageId = messageId, sourceTaskId = taskId, sourceRunId = runId, schemaVersion = schemaVersion))
                        }) { Text(stringResource(R.string.generative_ui_action_preview_use)) }
                        ActionPhaseText(phase)
                    }
                }
            }
        }
    }
}

@Composable
private fun TabsBlock(block: GenerativeUiBlock.Tabs, stateKey: String, stateStore: GenerativeUiStateStore) {
    var selected by rememberSaveable(stateKey) { mutableIntStateOf(stateStore.state(stateKey).selectedIndex.coerceAtLeast(0)) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            block.items.forEachIndexed { index, item ->
                val tabStateDescription = stringResource(
                    if (index == selected) R.string.generative_ui_state_selected
                    else R.string.generative_ui_state_not_selected,
                )
                TextButton(
                    onClick = { selected = index; stateStore.update(stateKey) { it.copy(selectedIndex = index) } },
                    modifier = Modifier.semantics { stateDescription = tabStateDescription },
                ) { Text(item.label) }
            }
        }
        Text(block.items[selected.coerceIn(block.items.indices)].body, color = AiriTheme.onSurface, fontSize = 12.sp)
    }
}

@Composable
private fun TimelineBlock(block: GenerativeUiBlock.Timeline) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        block.items.forEachIndexed { index, item ->
            Row(
                modifier = Modifier.semantics { contentDescription = listOfNotNull(item.label, item.detail, item.status).joinToString(", ") },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text("${index + 1}", color = AiriTheme.primary, fontWeight = FontWeight.Bold)
                Column {
                    Text(item.label, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    item.detail?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp) }
                    item.status?.let { Text(it, color = AiriTheme.primary, fontSize = 12.sp) }
                }
            }
        }
    }
}

@Composable
private fun DiagramBlock(block: GenerativeUiBlock.Diagram, stateKey: String, stateStore: GenerativeUiStateStore) {
    var selectedNodeId by remember(stateKey) { mutableStateOf(stateStore.state(stateKey).selectedNodeId) }
    val selected = block.nodes.firstOrNull { it.id == selectedNodeId }
    val connected = block.edges.filter { it.from == selectedNodeId || it.to == selectedNodeId }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrowOrSingleNode = maxWidth < 360.dp || block.nodes.size == 1
            if (narrowOrSingleNode) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    block.nodes.forEach { node ->
                        DiagramNodeCard(node, selectedNodeId) {
                            selectedNodeId = node.id
                            stateStore.update(stateKey) { it.copy(selectedNodeId = node.id) }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    block.nodes.forEach { node ->
                        DiagramNodeCard(node, selectedNodeId) {
                            selectedNodeId = node.id
                            stateStore.update(stateKey) { it.copy(selectedNodeId = node.id) }
                        }
                    }
                }
            }
        }
        selected?.let { node ->
            Text(node.description ?: node.label, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            connected.forEach { edge ->
                val suffix = edge.label?.let { stringResource(R.string.generative_ui_edge_label_suffix, it) }.orEmpty()
                Text(stringResource(R.string.generative_ui_edge, edge.from, edge.to, suffix), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun DiagramNodeCard(node: DiagramNode, selectedNodeId: String?, onSelect: () -> Unit) {
    Card(
        modifier = Modifier
            .sizeIn(minWidth = 120.dp, minHeight = 70.dp)
            .clickable(onClick = onSelect)
            .semantics {
                contentDescription = node.description?.let { "${node.label}: $it" } ?: node.label
                role = Role.Button
            },
        colors = CardDefaults.cardColors(containerColor = if (selectedNodeId == node.id) AiriTheme.primary.copy(alpha = 0.22f) else AiriTheme.surface.copy(alpha = 0.85f)),
        shape = AIRIShapes.sm,
    ) {
        Column(Modifier.padding(9.dp).sizeIn(minWidth = 120.dp, minHeight = 70.dp)) {
            Text(node.label, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 2)
            node.description?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, maxLines = 2) }
        }
    }
}

@Composable
private fun FormBlock(block: GenerativeUiBlock.Form, onAction: (GenerativeUiAction) -> Unit, sourceExecutionId: String?, sourceMessageId: String?, sourceTaskId: String?, sourceRunId: String?, schemaVersion: Int, stateKey: String, stateStore: GenerativeUiStateStore) {
    var savedValues by rememberSaveable(stateKey) { mutableStateOf(stateStore.state(stateKey).formValues) }
    val values = remember(stateKey, savedValues) {
        mutableStateMapOf<String, String>().apply { putAll(savedValues) }
    }
    var submitted by rememberSaveable(stateKey) { mutableStateOf(stateStore.state(stateKey).submitted) }
    var expandedSelect by rememberSaveable(stateKey) { mutableStateOf<String?>(null) }
    val missingRequired = block.fields.any { it.required && values[it.id].orEmpty().isBlank() }
    // The compiler re-validates dates when the action is rebuilt, so an impossible day is caught here, where it can be fixed.
    val invalidDate = block.fields.any {
        it.kind == FormFieldKind.DATE && values[it.id].orEmpty().isNotBlank() && !GenerativeUiDateInput.isValidIsoDate(values[it.id].orEmpty().trim())
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        block.fields.forEach { field ->
            val label = field.label + if (field.required) " *" else ""
            val update: (String) -> Unit = { value ->
                values[field.id] = value.take(500)
                savedValues = values.toMap()
                stateStore.update(stateKey) { it.copy(formValues = savedValues, submitted = false) }
                submitted = false
            }
            when (field.kind) {
                FormFieldKind.SELECT -> {
                    TextButton(onClick = { expandedSelect = field.id }, modifier = Modifier.fillMaxWidth()) { Text("$label: ${values[field.id].orEmpty()}") }
                    DropdownMenu(expanded = expandedSelect == field.id, onDismissRequest = { expandedSelect = null }) {
                        field.options.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { update(option); expandedSelect = null }) }
                    }
                }
                FormFieldKind.SLIDER -> {
                    // Tick marks only when few and exact: a 0..1,000,000 slider used to ask Material for a million ticks.
                    val spec = remember(field.min, field.max, field.step) { SliderSpec.of(field.min, field.max, field.step) }
                    val current = spec.snap(values[field.id]?.toFloatOrNull()?.takeIf { it.isFinite() } ?: spec.min)
                    Text("$label: ${formatNumber(current)}", color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                    Slider(
                        value = current,
                        onValueChange = { update(GenerativeUiNumberFormat.plain(spec.snap(it))) },
                        valueRange = spec.min..spec.max,
                        steps = spec.tickSteps,
                    )
                }
                FormFieldKind.TEXT, FormFieldKind.DATE -> {
                    // Keep the field name as an exact text node. The required marker
                    // is a separate node so accessibility/test queries can discover the
                    // localized label without having to know presentation punctuation.
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(field.label, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                        if (field.required) {
                            Text("*", color = AiriTheme.error, fontSize = 12.sp)
                        }
                    }
                    OutlinedTextField(
                        value = values[field.id].orEmpty(),
                        onValueChange = update,
                        label = null,
                        placeholder = field.placeholder?.let { value -> { Text(value) } } ?: if (field.kind == FormFieldKind.DATE) ({ Text(stringResource(R.string.generative_ui_date_placeholder)) }) else null,
                        singleLine = true,
                        isError = (submitted && field.required && values[field.id].orEmpty().isBlank()) ||
                            (field.kind == FormFieldKind.DATE && values[field.id].orEmpty().isNotBlank() &&
                                !GenerativeUiDateInput.isValidIsoDate(values[field.id].orEmpty().trim())),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = submitted && (missingRequired || invalidDate),
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Text(
                stringResource(if (missingRequired) R.string.generative_ui_required_fields else R.string.generative_ui_invalid_date),
                color = AiriTheme.error,
                fontSize = 12.sp,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        val phase = stateStore.actionPhase(sourceMessageId, block.actionId)
        Button(
            enabled = phase?.locksControl != true,
            onClick = {
                if (missingRequired || invalidDate) {
                    submitted = true
                    stateStore.update(stateKey) { it.copy(submitted = true) }
                } else {
                    onAction(GenerativeUiAction(block.actionId, values.toMap(), sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, schemaVersion = schemaVersion))
                }
            },
            modifier = Modifier.align(Alignment.End),
            shape = AIRIShapes.md,
        ) { Text(block.submitLabel) }
        ActionPhaseText(phase)
    }
}

@Composable
private fun ActionsBlock(block: GenerativeUiBlock.Actions, onAction: (GenerativeUiAction) -> Unit, onLocalAction: (GenerativeUiAction) -> Unit, sourceExecutionId: String?, sourceMessageId: String?, sourceTaskId: String?, sourceRunId: String?, schemaVersion: Int, stateStore: GenerativeUiStateStore) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        block.options.forEach { option ->
            val phase = stateStore.actionPhase(sourceMessageId, option.id)
            Button(
                enabled = phase?.locksControl != true,
                onClick = {
                    if (option.local) {
                        // Local actions are intentionally limited to UI state transitions;
                        // they never execute connectors or mutate external data.
                        val localAction = GenerativeUiAction(option.id, mapOf("prompt" to option.prompt), sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, schemaVersion = schemaVersion)
                        stateStore.setActionPhase(sourceMessageId, option.id, GenerativeUiStateStore.ActionPhase.SUCCEEDED)
                        onLocalAction(localAction)
                    } else {
                        onAction(GenerativeUiAction(option.id, mapOf("prompt" to option.prompt), sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, schemaVersion = schemaVersion))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = AIRIShapes.md,
            ) { Text(option.label) }
            ActionPhaseText(phase)
        }
    }
}

@Composable
private fun ActionPhaseText(phase: GenerativeUiStateStore.ActionPhase?) {
    phase?.let {
        Text(
            stringResource(R.string.generative_ui_action_phase, it.name.lowercase()),
            color = AiriTheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun RouteBlock(block: GenerativeUiBlock.Route) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        block.stops.forEachIndexed { index, stop ->
            Row(
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = buildString {
                        append("${index + 1}. ${stop.label}, ${stop.location}")
                        if (stop.latitude != null && stop.longitude != null) append(", ${stop.latitude}, ${stop.longitude}")
                    }
                },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text("${index + 1}", color = CosmicAccentAlt, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Column {
                    Text(stop.label, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(stop.location, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                    if (stop.latitude != null && stop.longitude != null) {
                        Text("${stop.latitude}, ${stop.longitude}", color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun TableBlock(block: GenerativeUiBlock.Table) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).semantics {
            contentDescription = (block.headers + block.rows.flatten()).joinToString(", ")
        }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                block.headers.forEach { header ->
                    Surface(color = AiriTheme.surfaceVariant, shape = AIRIShapes.sm) {
                        Text(
                            header,
                            color = AiriTheme.onBackground,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            softWrap = true,
                            modifier = Modifier.padding(9.dp).widthIn(min = 118.dp),
                        )
                    }
                }
            }
            block.rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    row.forEach { cell ->
                        Surface(color = AiriTheme.surface.copy(alpha = 0.8f), shape = AIRIShapes.sm) {
                            Text(
                                cell,
                                color = AiriTheme.onSurface,
                                fontSize = 12.sp,
                                softWrap = true,
                                modifier = Modifier.padding(9.dp).widthIn(min = 118.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChecklistBlock(block: GenerativeUiBlock.Checklist, stateKey: String, stateStore: GenerativeUiStateStore) {
    var savedChecked by rememberSaveable(stateKey) {
        mutableStateOf(stateStore.state(stateKey).checkedItems.ifEmpty { block.items.associate { it.id to it.initiallyChecked } })
    }
    val checked = remember(stateKey, savedChecked) {
        mutableStateMapOf<String, Boolean>().apply {
            putAll(savedChecked)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        block.items.forEach { item ->
            val itemStateDescription = stringResource(
                if (checked[item.id] == true) R.string.generative_ui_state_checked
                else R.string.generative_ui_state_not_checked,
            )
            Row(
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = listOfNotNull(item.label, item.detail).joinToString(", ")
                    stateDescription = itemStateDescription
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked[item.id] == true, onCheckedChange = {
                    checked[item.id] = it
                    savedChecked = checked.toMap()
                    stateStore.update(stateKey) { it.copy(checkedItems = savedChecked) }
                })
                Column(Modifier.weight(1f)) {
                    Text(item.label, color = AiriTheme.onBackground, fontSize = 13.sp)
                    item.detail?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp) }
                }
            }
        }
    }
}

@Composable
private fun RatingBlock(
    block: GenerativeUiBlock.Rating,
    onAction: (GenerativeUiAction) -> Unit,
    sourceExecutionId: String?,
    sourceMessageId: String?,
    sourceTaskId: String?,
    sourceRunId: String?,
    schemaVersion: Int,
    stateKey: String,
    stateStore: GenerativeUiStateStore,
) {
    var value by rememberSaveable(stateKey) { mutableIntStateOf(stateStore.state(stateKey).ratingValues[block.id] ?: block.initialValue) }
    val phase = block.actionId?.let { stateStore.actionPhase(sourceMessageId, it) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        block.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        Text(block.label, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
        Row(
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${block.label}: $value/${block.maximum}" },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            (1..block.maximum).forEach { candidate ->
                val selected = candidate <= value
                TextButton(
                    enabled = phase?.locksControl != true,
                    onClick = {
                        value = candidate
                        stateStore.update(stateKey) { it.copy(ratingValues = it.ratingValues + (block.id to candidate), submitted = false) }
                    },
                    modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                ) { Text(if (selected) "★" else "☆", color = if (selected) AiriTheme.primary else AiriTheme.onSurfaceVariant, fontSize = 24.sp) }
            }
        }
        if (block.actionId != null) {
            Button(
                enabled = value in 1..block.maximum && phase?.locksControl != true,
                onClick = { onAction(GenerativeUiAction(block.actionId, mapOf("value" to value.toString()), sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, schemaVersion = schemaVersion)) },
                modifier = Modifier.align(Alignment.End),
                shape = AIRIShapes.md,
            ) { Text(stringResource(R.string.generative_ui_rating_submit)) }
            ActionPhaseText(phase)
        }
    }
}

private fun formatNumber(value: Float): String = GenerativeUiNumberFormat.display(value)


@Composable
private fun ArtifactDiffBlock(
    block: GenerativeUiBlock.DiffViewer,
    manager: ArtifactManager?,
    projectId: String,
    onOpenArtifact: (String) -> Unit,
) {
    val result by produceState<GenUiArtifactWorkspaceResult?>(null, manager, projectId, block.beforeArtifactId, block.afterArtifactId) {
        value = manager?.let { GenUiArtifactWorkspace.diff(it, projectId, block.beforeArtifactId, block.afterArtifactId) }
            ?: GenUiArtifactWorkspaceResult.Unavailable
    }
    Card(colors = CardDefaults.cardColors(containerColor = AiriTheme.surface.copy(alpha = 0.72f)), shape = AIRIShapes.md) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (val loaded = result) {
                null -> androidx.compose.material3.CircularProgressIndicator()
                GenUiArtifactWorkspaceResult.Unavailable -> Text(stringResource(R.string.artifact_load_failed), color = AiriTheme.onSurfaceVariant)
                is GenUiArtifactWorkspaceResult.Diff -> {
                    Text(block.title ?: "${loaded.beforeName} → ${loaded.afterName}", color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { onOpenArtifact(block.afterArtifactId) }) { Text(stringResource(R.string.artifact_open)) }
                    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        loaded.rows.forEach { row ->
                            Text("${row.marker} ${row.text}", color = when (row.marker) { "+" -> AiriTheme.primary; "−" -> AiriTheme.error; else -> AiriTheme.onSurfaceVariant }, fontSize = 12.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, maxLines = 2)
                        }
                    }
                }
                is GenUiArtifactWorkspaceResult.Data -> Unit
            }
        }
    }
}

@Composable
private fun ArtifactDataBlock(
    block: GenerativeUiBlock.DataWorkspace,
    manager: ArtifactManager?,
    projectId: String,
    onOpenArtifact: (String) -> Unit,
) {
    val result by produceState<GenUiArtifactWorkspaceResult?>(null, manager, projectId, block.artifactId, block.format) {
        value = manager?.let { GenUiArtifactWorkspace.data(it, projectId, block.artifactId, block.format) }
            ?: GenUiArtifactWorkspaceResult.Unavailable
    }
    Card(colors = CardDefaults.cardColors(containerColor = AiriTheme.surface.copy(alpha = 0.72f)), shape = AIRIShapes.md) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (val loaded = result) {
                null -> androidx.compose.material3.CircularProgressIndicator()
                GenUiArtifactWorkspaceResult.Unavailable -> Text(stringResource(R.string.artifact_load_failed), color = AiriTheme.onSurfaceVariant)
                is GenUiArtifactWorkspaceResult.Data -> {
                    Text(block.title ?: loaded.name, color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { onOpenArtifact(block.artifactId) }) { Text(stringResource(R.string.artifact_open)) }
                    TableBlock(GenerativeUiBlock.Table(block.id, null, loaded.headers, loaded.rows))
                }
                is GenUiArtifactWorkspaceResult.Diff -> Unit
            }
        }
    }
}

/** Web links stay inside AIRI; anything else goes to the system. */
private fun openLink(context: android.content.Context, fallback: androidx.compose.ui.platform.UriHandler, url: String) {
    runCatching {
        if (url.startsWith("https://")) com.airi.assistant.agent.browser.AiriBrowser.openPage(context, url)
        else fallback.openUri(url)
    }
}
