package com.airi.assistant.ui.generative

import com.airi.assistant.ui.theme.CosmicAccentAlt
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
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
) {
    val effectiveStateStore = stateStore ?: remember { GenerativeUiStateStore() }
    val actionVersion by effectiveStateStore.actionVersion.collectAsState()
    @Suppress("UNUSED_VARIABLE")
    val observedActionVersion = actionVersion
    val document = compiled.document
    val accessibleResponseLabel = document.title ?: stringResource(R.string.generative_ui_accessible_response)
    var pendingAction by remember(compiled) { mutableStateOf<GenerativeUiAction?>(null) }
    var expanded by remember(compiled) { mutableStateOf(false) }
    val hasInteractiveContent = document.blocks.any { block ->
        block is GenerativeUiBlock.Actions || block is GenerativeUiBlock.Form ||
            block is GenerativeUiBlock.Approval || block is GenerativeUiBlock.Rating ||
            block is GenerativeUiBlock.Cards && block.items.any { it.actionId != null }
    }
    val requestAction: (GenerativeUiAction) -> Unit = { pendingAction = it }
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
        colors = CardDefaults.cardColors(containerColor = AiriTheme.surfaceVariant.copy(alpha = 0.72f)),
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
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            key(actionVersion) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        if (hasInteractiveContent) R.string.generative_ui_interactive_verified
                        else R.string.generative_ui_static_verified,
                    ),
                    color = AiriTheme.primary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (allowExpand) {
                    OutlinedButton(
                        onClick = { expanded = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) { Text(stringResource(R.string.generative_ui_open_expanded), fontSize = 11.sp) }
                }
            }
            document.title?.let { Text(it, color = AiriTheme.onBackground, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
            document.description?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 13.sp) }
            Text(
                text = stringResource(R.string.generative_ui_source, sourceTaskId.orEmpty(), sourceRunId.orEmpty(), sourceExecutionId.orEmpty()),
                color = AiriTheme.onSurfaceVariant,
                fontSize = 10.sp,
            )
            document.blocks.forEach { block ->
                // The closed catalog is also checked at the final rendering boundary.
                // A future/unknown block cannot silently become an arbitrary Compose node.
                if (GenerativeUiComponentCatalog.find(block) != null) when (block) {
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
                    is GenerativeUiBlock.Actions -> ActionsBlock(block, requestAction, onLocalAction, sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, document.version, effectiveStateStore)
                    is GenerativeUiBlock.Route -> RouteBlock(block)
                    is GenerativeUiBlock.Table -> TableBlock(block)
                    is GenerativeUiBlock.Checklist -> ChecklistBlock(block, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.Rating -> RatingBlock(block, requestAction, sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, document.version, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.Approval -> ApprovalBlock(block, requestAction, sourceExecutionId, sourceMessageId, sourceTaskId, sourceRunId, document.version, GenerativeUiStateStore.key(sourceMessageId, block.id, document.version), effectiveStateStore)
                    is GenerativeUiBlock.DiffViewer -> ArtifactDiffBlock(block, artifactManager, artifactProjectId, onOpenArtifact)
                    is GenerativeUiBlock.DataWorkspace -> ArtifactDataBlock(block, artifactManager, artifactProjectId, onOpenArtifact)
                }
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
                        Text(stringResource(R.string.generative_ui_open_artifact, reference.artifactId), fontSize = 11.sp)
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
            Text(stringResource(R.string.run_approval_countdown, (((block.expiresAt - System.currentTimeMillis()).coerceAtLeast(0L)) / 1000L).toInt()), color = AiriTheme.onSurfaceVariant, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(enabled = !terminal, onClick = { submit(block.approveActionId, ApprovalPhase.APPROVED) }) { Text(stringResource(R.string.run_approval_allow_once)) }
                TextButton(enabled = !terminal, onClick = { submit(block.denyActionId, ApprovalPhase.DENIED) }) { Text(stringResource(R.string.run_approval_deny), color = Color(0xFFFF6B6B)) }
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
    Card(modifier = Modifier.semantics { contentDescription = listOfNotNull(block.title, block.value, block.supportingText).joinToString(", ") }, colors = CardDefaults.cardColors(containerColor = AiriTheme.surface.copy(alpha = 0.72f)), shape = AIRIShapes.md) {
        Column(Modifier.padding(12.dp)) {
            block.title?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp) }
            Text(block.value, color = AiriTheme.onBackground, fontWeight = FontWeight.Bold, fontSize = 27.sp)
            block.supportingText?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp) }
        }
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
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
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
                Text("${formatNumber(value)}${block.unit.orEmpty()}", color = AiriTheme.onBackground, fontSize = 11.sp)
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
                    fontSize = 10.sp,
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
                    fontSize = 11.sp,
                )
            }
        }
    }
}

@Composable
private fun ImageBlock(block: GenerativeUiBlock.Image) {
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
            Text(stringResource(R.string.generative_ui_image_privacy_notice), color = AiriTheme.onSurfaceVariant, fontSize = 11.sp)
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
                    item.detail?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 11.sp) }
                    item.status?.let { Text(it, color = AiriTheme.primary, fontSize = 10.sp) }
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
                Text(stringResource(R.string.generative_ui_edge, edge.from, edge.to, suffix), color = AiriTheme.onSurfaceVariant, fontSize = 11.sp)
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
            node.description?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 10.sp, maxLines = 2) }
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
            fontSize = 11.sp,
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
                        Text("${stop.latitude}, ${stop.longitude}", color = AiriTheme.onSurfaceVariant, fontSize = 11.sp)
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
                    item.detail?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 11.sp) }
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
