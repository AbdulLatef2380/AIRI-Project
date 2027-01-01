package com.airi.assistant.ui.text

import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import com.airi.assistant.ui.viewmodel.ToolResultPresentationPolicy
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.generative.GenerativeUiAction
import com.airi.assistant.ui.generative.GenerativeUiCompiler
import com.airi.assistant.ui.generative.CompiledGenerativeUi
import com.airi.assistant.ui.generative.GenerativeUiRenderer
import com.airi.assistant.ui.generative.GenerativeUiValidationFailure
import com.airi.assistant.ui.generative.GenerativeUiStateStore
import com.airi.assistant.ui.generative.GenerativeUiStreamParser
import com.airi.assistant.ui.generative.GenerativeUiMessageProjectionPolicy
import com.airi.assistant.ui.generative.GenerativeUiCorrelation
import com.airi.assistant.ui.generative.GenerativeUiLayoutDecision
import com.airi.assistant.ui.generative.GenerativeUiLayoutDecisionPolicy
import com.airi.assistant.ui.generative.GenUiArtifactReference
import com.airi.assistant.memory.entity.ChatMessagePart
import com.airi.assistant.memory.entity.ChatMessagePartsCodec
import com.airi.assistant.workspace.ArtifactManager

/** Routes assistant content to shared presentation primitives across all providers. */
@Composable
fun ContentAwareMessageRenderer(
    text: String,
    modifier: Modifier = Modifier,
    isStreaming: Boolean = false,
    messageId: String = "",
    toolOutputs: List<AssistantToolOutput> = emptyList(),
    messageParts: List<ChatMessagePart> = emptyList(),
    conversationContext: AssistantConversationContext = AssistantConversationContext(),
    onContentAction: (ContentTarget, ContentUnitAction) -> Unit,
    onLinkClick: ((AssistantLink) -> Unit)? = null,
    onCopyResult: ((String) -> Boolean)? = null,
    onGenerativeUiAction: (GenerativeUiAction) -> Unit = {},
    onLocalGenerativeUiAction: (GenerativeUiAction) -> Unit = {},
    generativeUiExecutionId: String? = null,
    generativeUiTaskId: String? = null,
    generativeUiRunId: String? = null,
    generativeUiStateStore: GenerativeUiStateStore? = null,
    artifactProjectId: String = "",
    artifactManager: ArtifactManager? = null,
    onOpenArtifact: (String) -> Unit = {},
    genUiArtifactReferences: List<GenUiArtifactReference> = emptyList(),
    /** Component default stays enabled for isolated previews/tests; ChatScreen supplies rollout. */
    generativeUiEnabled: Boolean = true,
    suppressInteractiveUi: Boolean = false,
) {
    // Streaming is a cheaper presentation mode (audit 5.2). The reply is split into a stable
    // prefix (complete paragraphs / closed code fences) and a short growing tail. The prefix goes
    // through the normal planner + Markdown path, but its text only changes when a block
    // completes, so the remember(...) keys below stay valid across tokens and nothing is
    // re-planned or re-parsed per token. Only the tail is re-rendered while streaming. The final
    // message is rendered normally once isStreaming becomes false.
    if (isStreaming) {
        // Blocks that are already complete are drawn while the rest of the answer is written.
        val draft = remember(text, generativeUiEnabled, suppressInteractiveUi) {
            if (generativeUiEnabled && !suppressInteractiveUi) GenerativeUiStreamParser.preview(text) else null
        }
        if (draft != null) {
            Column(modifier = modifier.fillMaxWidth()) {
                draft.surfaces.forEachIndexed { index, surface ->
                    key(index) {
                        surface.leadingText.takeIf(String::isNotBlank)?.let { prose ->
                            BidiAwareMarkdownRenderer(text = prose, modifier = Modifier.fillMaxWidth(), isStreaming = true, onLinkClick = onLinkClick)
                        }
                        GenerativeUiRenderer(
                            // Only the surface, so prose arriving after it does not reset what was opened.
                            compiled = CompiledGenerativeUi(surface.document, ""),
                            sourceMessageId = GenerativeUiStateStore.DRAFT_MESSAGE_ID,
                            stateStore = generativeUiStateStore,
                            allowExpand = false,
                            interactive = false,
                        )
                    }
                }
                draft.trailingText.takeIf(String::isNotBlank)?.let { trailing ->
                    BidiAwareMarkdownRenderer(text = trailing, modifier = Modifier.fillMaxWidth(), isStreaming = true, onLinkClick = onLinkClick)
                }
            }
            return
        }
        // An airi-ui block that is still being written is a half-finished JSON document. Showing it
        // as a code card exposes raw payload to the person; it is withheld until the fence closes,
        // and the finished message then renders it as a validated surface.
        val split = remember(text, generativeUiEnabled) {
            StreamingTextSplitter.split(
                if (generativeUiEnabled) GenerativeUiCompiler.withoutGenerativeUi(text) else text,
            )
        }
        Column(modifier = modifier.fillMaxWidth()) {
            if (split.stable.isNotEmpty() || toolOutputs.isNotEmpty()) {
                ContentAwareMessageRenderer(
                    text = split.stable,
                    modifier = Modifier.fillMaxWidth(),
                    isStreaming = false,
                    messageId = messageId,
                    toolOutputs = toolOutputs,
                    // `text` is a slice of the live stream; message parts describe the finished message.
                    messageParts = emptyList(),
                    conversationContext = conversationContext,
                    onContentAction = onContentAction,
                    onLinkClick = onLinkClick,
                    onCopyResult = onCopyResult,
                    onGenerativeUiAction = onGenerativeUiAction,
                    onLocalGenerativeUiAction = onLocalGenerativeUiAction,
                    generativeUiExecutionId = generativeUiExecutionId,
                    generativeUiTaskId = generativeUiTaskId,
                    generativeUiRunId = generativeUiRunId,
                    generativeUiStateStore = generativeUiStateStore,
                    artifactProjectId = artifactProjectId,
                    artifactManager = artifactManager,
                    onOpenArtifact = onOpenArtifact,
                    genUiArtifactReferences = genUiArtifactReferences,
                    generativeUiEnabled = generativeUiEnabled,
                    suppressInteractiveUi = true,
                )
            }
            if (split.tail.isNotEmpty()) {
                // Keep the growing tail on the normal unit-planner path. An open
                // code fence must expose the same copy contract as a completed
                // card, while retaining complete=false in its target.
                ContentAwareMessageRenderer(
                    text = split.tail,
                    modifier = Modifier.fillMaxWidth(),
                    isStreaming = false,
                    messageId = messageId,
                    onContentAction = onContentAction,
                    onLinkClick = onLinkClick,
                    onCopyResult = onCopyResult,
                    onGenerativeUiAction = onGenerativeUiAction,
                    onLocalGenerativeUiAction = onLocalGenerativeUiAction,
                    generativeUiExecutionId = generativeUiExecutionId,
                    generativeUiTaskId = generativeUiTaskId,
                    generativeUiRunId = generativeUiRunId,
                    generativeUiStateStore = generativeUiStateStore,
                    artifactProjectId = artifactProjectId,
                    artifactManager = artifactManager,
                    onOpenArtifact = onOpenArtifact,
                    genUiArtifactReferences = genUiArtifactReferences,
                    generativeUiEnabled = generativeUiEnabled,
                    suppressInteractiveUi = suppressInteractiveUi,
                )
            }
        }
        return
    }
    val resolvedMessageId = messageId.ifBlank {
        remember { "message-${text.hashCode().toUInt().toString(16)}" }
    }
    val rendererText = ChatMessagePartsCodec.textForRenderer(messageParts, text)
    val verifiedExternalLinks = remember(toolOutputs) {
        toolOutputs.flatMap { AssistantLinkPolicy.verifiedExternalLinksFromToolText(it.text) }.toSet()
    }
    val contentSession = remember(resolvedMessageId) { AdaptiveContentSession(resolvedMessageId) }
    // The raw airi-ui payload is interface data: it is never shown as a code card.
    val visibleText = remember(rendererText, generativeUiEnabled) {
        if (generativeUiEnabled) GenerativeUiCompiler.withoutGenerativeUi(rendererText) else rendererText
    }
    val plan = remember(visibleText, isStreaming, resolvedMessageId, toolOutputs) {
        contentSession.plan(visibleText, isStreaming, toolOutputs)
    }
    val presentation = remember(rendererText, isStreaming, conversationContext) {
        AssistantResponsePresentationPolicy.plan(rendererText, isStreaming, conversationContext)
    }
    // A normal chat turn has an execution owner but does not necessarily create
    // a durable task/run. GenUI still needs stable correlation in that case;
    // interactive actions remain subject to their separate runtime gates.
    val effectiveGenerativeUiExecutionId = generativeUiExecutionId?.takeIf(String::isNotBlank)
    val effectiveGenerativeUiTaskId = generativeUiTaskId?.takeIf(String::isNotBlank)
        ?: effectiveGenerativeUiExecutionId?.let { "execution:$it" }
    val effectiveGenerativeUiRunId = generativeUiRunId?.takeIf(String::isNotBlank)
        ?: effectiveGenerativeUiExecutionId?.let { "run:$it" }
    // The decision depends on message identity and durable execution identity as
    // well as on the text. Chat messages can be composed before task/run metadata
    // arrives; omitting those inputs would permanently cache the plain-text path.
    // Compose invalidates remember when any key changes, so late metadata now
    // promotes the already-rendered message to its validated GEN-UI surface.
    val compiledUi = remember(
        rendererText,
        isStreaming,
        presentation.composition,
        suppressInteractiveUi,
        resolvedMessageId,
        effectiveGenerativeUiExecutionId,
        effectiveGenerativeUiTaskId,
        effectiveGenerativeUiRunId,
        generativeUiEnabled,
        messageParts,
    ) {
        if (!generativeUiEnabled || !presentation.composition.allowGenerativeUi || suppressInteractiveUi ||
            effectiveGenerativeUiTaskId.isNullOrBlank() || effectiveGenerativeUiRunId.isNullOrBlank() ||
            effectiveGenerativeUiExecutionId.isNullOrBlank()
        ) null
        else GenerativeUiCompiler.compile(rendererText)?.let { compiled ->
            if (GenerativeUiMessageProjectionPolicy.mayPresent(
                    parts = messageParts,
                    compiled = compiled,
                    messageId = resolvedMessageId,
                    taskId = effectiveGenerativeUiTaskId!!,
                    runId = effectiveGenerativeUiRunId!!,
                    executionId = effectiveGenerativeUiExecutionId,
                )
            ) {
                val evidence = ResponseEvidence(
                    hasAttachments = conversationContext.hasAttachments,
                    hasToolResults = conversationContext.hasToolOutputs,
                    hasRemoteSources = conversationContext.hasRemoteSources,
                    hasSkillsOrConnectors = conversationContext.hasSkillsOrConnectors,
                    hasFiles = conversationContext.hasFiles,
                    hasImages = conversationContext.hasImages,
                    hasAudio = conversationContext.hasAudio,
                    hasVideo = conversationContext.hasVideo,
                    hasPresentation = conversationContext.hasPresentation,
                    hasWebsite = conversationContext.hasWebsite,
                    hasApplication = conversationContext.hasApplication,
                    hasGame = conversationContext.hasGame,
                )
                val decision = GenerativeUiLayoutDecisionPolicy.decide(
                    composition = presentation.composition,
                    evidence = evidence,
                    compiled = compiled,
                    correlation = GenerativeUiCorrelation(
                        resolvedMessageId,
                        effectiveGenerativeUiExecutionId!!,
                        effectiveGenerativeUiTaskId!!,
                        effectiveGenerativeUiRunId!!,
                    ),
                )
                if (decision.accepted) compiled else null
            } else null
        }
    }
    val layoutDecision = remember(compiledUi, presentation.composition, conversationContext) {
        compiledUi?.let {
            GenerativeUiLayoutDecisionPolicy.decide(
                presentation.composition,
                ResponseEvidence(
                    hasAttachments = conversationContext.hasAttachments,
                    hasToolResults = conversationContext.hasToolOutputs,
                    hasRemoteSources = conversationContext.hasRemoteSources,
                    hasSkillsOrConnectors = conversationContext.hasSkillsOrConnectors,
                    hasFiles = conversationContext.hasFiles,
                    hasImages = conversationContext.hasImages,
                    hasAudio = conversationContext.hasAudio,
                    hasVideo = conversationContext.hasVideo,
                    hasPresentation = conversationContext.hasPresentation,
                    hasWebsite = conversationContext.hasWebsite,
                    hasApplication = conversationContext.hasApplication,
                    hasGame = conversationContext.hasGame,
                ),
                it,
                GenerativeUiCorrelation(
                    resolvedMessageId,
                    effectiveGenerativeUiExecutionId!!,
                    effectiveGenerativeUiTaskId!!,
                    effectiveGenerativeUiRunId!!,
                ),
            )
        }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        if (compiledUi != null) {
            compiledUi.surfaces.forEachIndexed { index, surface ->
                key(index) {
                    surface.leadingText.takeIf(String::isNotBlank)?.let { prose ->
                        BidiAwareMarkdownRenderer(
                            text = prose,
                            modifier = Modifier.fillMaxWidth(),
                            isStreaming = isStreaming,
                            onLinkClick = onLinkClick,
                            verifiedExternalLinks = verifiedExternalLinks,
                        )
                    }
                    GenerativeUiRenderer(
                        compiled = compiledUi.copy(document = surface.document),
                        onAction = onGenerativeUiAction,
                        onLocalAction = onLocalGenerativeUiAction,
                        sourceExecutionId = effectiveGenerativeUiExecutionId,
                        sourceMessageId = resolvedMessageId,
                        sourceTaskId = effectiveGenerativeUiTaskId,
                        sourceRunId = effectiveGenerativeUiRunId,
                        stateStore = generativeUiStateStore,
                        layoutDecision = layoutDecision,
                        artifactProjectId = artifactProjectId,
                        artifactManager = artifactManager,
                        onOpenArtifact = onOpenArtifact,
                        artifactReferences = if (index == compiledUi.surfaces.lastIndex) genUiArtifactReferences else emptyList(),
                    )
                }
            }
            compiledUi.trailingText.takeIf(String::isNotBlank)?.let { trailing ->
                BidiAwareMarkdownRenderer(
                    text = trailing,
                    modifier = Modifier.fillMaxWidth(),
                    isStreaming = isStreaming,
                    onLinkClick = onLinkClick,
                    verifiedExternalLinks = verifiedExternalLinks,
                )
            }
        } else {
            // A valid block that is only waiting for run metadata is not an error.
            if (generativeUiEnabled && !suppressInteractiveUi &&
                rendererText.contains("```airi-ui", ignoreCase = true) &&
                (visibleText.isBlank() || GenerativeUiCompiler.compile(rendererText) == null)
            ) {
                GenerativeUiValidationFailure(modifier = Modifier.fillMaxWidth())
            }
            plan.units.forEach { unit ->
                key(unit.id) {
                    val target = unit.toContentTarget(plan.messageId)
                    when (unit.kind) {
                        ContentUnitKind.PROSE -> BidiAwareMarkdownRenderer(
                            text = unit.source,
                            modifier = Modifier.fillMaxWidth(),
                            isStreaming = isStreaming,
                            onLinkClick = onLinkClick,
                            verifiedExternalLinks = verifiedExternalLinks,
                        )
                        ContentUnitKind.CODE,
                        ContentUnitKind.STRUCTURED_DATA -> BidiAwareMarkdownRenderer(
                            text = fencedUnit(unit),
                            modifier = Modifier.fillMaxWidth(),
                            isStreaming = isStreaming,
                            codeTargets = listOf(target),
                            onCopyCodeResult = onCopyResult,
                            onContentAction = onContentAction,
                            onLinkClick = onLinkClick,
                            verifiedExternalLinks = verifiedExternalLinks,
                        )
                        ContentUnitKind.TABLE -> MarkdownTableRenderer(
                            text = unit.source,
                            modifier = Modifier.fillMaxWidth(),
                            tableTarget = target,
                            onContentAction = onContentAction,
                            onLinkClick = onLinkClick,
                            verifiedExternalLinks = verifiedExternalLinks,
                        )
                    }
                }
            }
        }
        distinctAssistantToolOutputs(plan.toolOutputs).forEach { output ->
            key(output.id) {
                // ToolOutputCard is the canonical rendering for raw tool results. Rendering
                // an additional generic attachment chip duplicated file-producing results
                // beside AgentFileCards and added no information for text/data results.
                ToolOutputCard(output = output)
            }
        }
    }
}

@Composable
private fun ToolOutputCard(
    output: AssistantToolOutput,
) {
    var expanded by remember(output.id) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        color = AiriTheme.surfaceVariant,
        shape = AIRIShapes.sm,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
            // The whole header toggles the result. A lone copy icon here read as an empty card.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 40.dp)
                    .clickable(
                        onClickLabel = stringResource(
                            if (expanded) R.string.assistant_tool_output_hide
                            else R.string.assistant_tool_output_show,
                        ),
                    ) { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        R.string.assistant_tool_output_label,
                        com.airi.assistant.ui.activity.toolLabel(output.toolName),
                        output.step,
                    ),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = AiriTheme.onSurfaceVariant,
                )
            }
            if (expanded) {
                SelectionContainer {
                    Text(
                        // Re-apply the boundary at the final presentation sink. Restored or
                        // legacy messages may not have passed through the current producer.
                        text = ToolResultPresentationPolicy.safeEvidence(output.text),
                        color = AiriTheme.onSurface,
                        fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                }
            }
        }
    }
}

private fun fencedUnit(unit: AssistantContentUnit): String {
    val language = unit.language?.takeIf { it.isNotBlank() } ?: "text"
    val opening = "```$language\n"
    return if (unit.complete) "$opening${unit.source}\n```" else "$opening${unit.source}"
}

@Composable
private fun MarkdownTableRenderer(
    text: String,
    modifier: Modifier = Modifier,
    tableTarget: ContentTarget.Block,
    onContentAction: (ContentTarget, ContentUnitAction) -> Unit,
    onLinkClick: ((AssistantLink) -> Unit)? = null,
    verifiedExternalLinks: Set<String> = emptySet(),
) {
    val tableBounds = remember(text) { findTableBounds(text) }
    val rows = remember(tableBounds.table) { AdaptiveContentPolicy.parseMarkdownTable(tableBounds.table) }
    Column(modifier.fillMaxWidth()) {
        tableBounds.before.takeIf(String::isNotBlank)?.let { prose ->
            BidiAwareMarkdownRenderer(
                text = prose,
                fillWidth = false,
                onCopyCode = null,
                onLinkClick = onLinkClick,
                verifiedExternalLinks = verifiedExternalLinks,
            )
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(Modifier.fillMaxWidth()) {
                val columnCount = rows.maxOfOrNull { it.size } ?: 0
                val stackedRows = columnCount > 3
                if (stackedRows && rows.size > 1) {
                    val headers = rows.first()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        rows.drop(1).forEach { cells ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = AiriTheme.surface,
                                shape = AIRIShapes.sm,
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    cells.forEachIndexed { cellIndex, cell ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                text = headers.getOrNull(cellIndex).orEmpty(),
                                                color = AiriTheme.onSurfaceVariant,
                                                fontSize = 12.sp,
                                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                                modifier = Modifier.weight(0.38f),
                                            )
                                            BidiAwareMarkdownRenderer(
                                                text = cell,
                                                fillWidth = false,
                                                textColor = AiriTheme.onSurface,
                                                onCopyCode = null,
                                                onLinkClick = onLinkClick,
                                                verifiedExternalLinks = verifiedExternalLinks,
                                                modifier = Modifier.weight(0.62f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        rows.forEachIndexed { index, cells ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = if (index == 0) AiriTheme.surfaceVariant else AiriTheme.surface,
                                shape = AIRIShapes.sm,
                            ) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)) {
                                    cells.forEach { cell ->
                                        BidiAwareMarkdownRenderer(
                                            text = cell,
                                            fillWidth = false,
                                            textColor = AiriTheme.onSurface,
                                            onCopyCode = null,
                                            onLinkClick = onLinkClick,
                                            verifiedExternalLinks = verifiedExternalLinks,
                                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (tableTarget.canPerform(ContentUnitAction.COPY)) {
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                if (tableTarget.canPerform(ContentUnitAction.COPY)) {
                    IconButton(
                        onClick = { onContentAction(tableTarget, ContentUnitAction.COPY) },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.copy_table), tint = AiriTheme.onSurfaceVariant)
                    }
                }
            }
        }
        tableBounds.after.takeIf(String::isNotBlank)?.let { prose ->
            BidiAwareMarkdownRenderer(
                text = prose,
                fillWidth = false,
                onCopyCode = null,
                onLinkClick = onLinkClick,
                verifiedExternalLinks = verifiedExternalLinks,
            )
        }
    }
}

private data class TableBounds(val before: String, val table: String, val after: String)

private fun findTableBounds(text: String): TableBounds {
    val lines = text.lines()
    val separator = lines.indexOfFirst { it.trim().matches(TABLE_SEPARATOR) }
    if (separator <= 0) return TableBounds("", text, "")
    val headerWidth = rowWidth(lines[separator - 1])
    if (headerWidth < 2) return TableBounds("", text, "")
    var start = separator - 1
    while (start > 0 && rowWidth(lines[start - 1]) == headerWidth) start--
    var end = separator
    while (end + 1 < lines.size && rowWidth(lines[end + 1]) == headerWidth) end++
    return TableBounds(
        before = lines.subList(0, start).joinToString("\n"),
        table = lines.subList(start, end + 1).joinToString("\n"),
        after = lines.subList(end + 1, lines.size).joinToString("\n"),
    )
}

private fun rowWidth(line: String): Int =
    AdaptiveContentPolicy.parseMarkdownTable(line).firstOrNull()?.size ?: 0

private val TABLE_SEPARATOR = Regex(
    "^\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)+\\|?$",
)
