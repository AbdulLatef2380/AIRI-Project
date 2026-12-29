package com.airi.assistant.ui.screens

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.airi.assistant.R
import com.airi.assistant.ui.theme.*
import com.airi.assistant.ai.smartreply.SmartReply
import com.airi.assistant.ui.viewmodel.ChatInputSuggestion
import com.airi.assistant.ui.viewmodel.ModelUiState

/**
 * AdvancedChatInputBar —  replacement for AiriChatInputBar.
 *
 * Adds a dynamic action toolbar above the existing input bar:
 *  - Tool Picker: quick access to active tools (web, calculator, calendar, code)
 *  - Skill Picker: browse and activate installed skills
 *  - Plan Mode: toggle step-by-step agent planning before execution
 *  - Dynamic action chips that adapt to context
 *
 * All existing AiriChatInputBar parameters are passed through unchanged.
 */
@Composable
fun AdvancedChatInputBar(
    modelState:             ModelUiState,
    isGenerating:           Boolean,
    isDispatchingAttachment: Boolean = false,
    isLongTextConversionInFlight: Boolean = false,
    voiceInput:             String,
    voicePartial:           String                  = "",
    voiceState:             VoiceSessionState       = VoiceSessionState.IDLE,
    isVadInterrupting:      Boolean                 = false,
    liveChatActive:         Boolean                 = false,
    voicePreparing:         Boolean                 = false,
    voiceLevel:             StateFlow<Float>        = MutableStateFlow(0f),
    onEndVoice:             () -> Unit              = {},
    smartReplies:           List<SmartReply>        = emptyList(),
    onSend:                 (String, () -> Unit) -> Unit,
    onCancel:               () -> Unit              = {},
    onSmartReply:           (String) -> Unit        = {},
    onSmartReplyEdit:       (String) -> Unit        = {},
    onSmartReplyDismiss:    () -> Unit              = {},
    onPickImage:            () -> Unit              = {},
    onPickVideo:            () -> Unit              = {},
    onPickText:             () -> Unit              = {},
    onPickFile:             () -> Unit              = {},
    onPickRecentFile:       () -> Unit              = {},
    onTakePhoto:            () -> Unit              = {},
    onMicClick:             () -> Unit,
    onVoiceChatClick:       () -> Unit,
    onVoiceConsumed:        () -> Unit,
    onOpenModels:           () -> Unit,
    onNavigate:             (String) -> Unit        = {},
    // : called when user converts large prompt to attached file
    onStageFile:            (android.net.Uri) -> Unit = {},
    draftText:              String                  = "",
    onDraftTextChanged:     (String) -> Unit        = {},
    externalInputText:      String?                 = null,
    onExternalInputConsumed: () -> Unit             = {},
    onUserStartedTyping:    () -> Unit              = {},
    hasUserSentMessage:     Boolean                 = false,
    onOpenToolPicker:       () -> Unit              = {},
    onOpenSkillPicker:      () -> Unit              = {},
    onOpenPromptBuilder:    () -> Unit              = {},
    isPlanModeActive:       Boolean                 = false,
    onPlanModeToggle:       () -> Unit              = {},
    activeToolCount:        Int                     = 0,
    activeSkillCount:       Int                     = 0,
    onWebClick:             () -> Unit              = {},
    onCodeClick:            () -> Unit              = {},
    skillSuggestions:       List<ChatInputSuggestion> = emptyList(),
    knowledgeSuggestions:   List<ChatInputSuggestion> = emptyList(),
    onSkillQueryChanged:    (String) -> Unit         = {},
    onKnowledgeQueryChanged:(String) -> Unit         = {},
    // Attachments inside the pill
    attachments:            List<com.airi.assistant.domain.ChatAttachment> = emptyList(),
    onRemoveAttachment:     (String) -> Unit        = {},
    onDropFiles:            (List<android.net.Uri>) -> Unit = {}
    ,onPrefillInput:        (String) -> Unit        = {}
    ,bottomNavVisible:      Boolean                 = false
    ,onBottomNavToggle:     () -> Unit              = {}
    ,imageInputEnabled:     Boolean                 = true
    ,agentTaskLabel:        String                  = ""
    ,agentCompletedSteps:   Int                     = 0
    ,agentTotalSteps:       Int                     = 0
    ,agentTaskCompleted:    Boolean                 = false
    // A creation mode belongs to one conversation.
    ,sessionKey:            String                  = ""
) {
    // Track focus state to collapse toolbar when idle
    var hasFocus by remember { mutableStateOf(false) }
    var toolbarDismissed by rememberSaveable { mutableStateOf(false) }
    val bottomNavDescription = stringResource(
        if (bottomNavVisible) R.string.cd_collapse_input else R.string.cd_expand_input
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(bottomNavVisible) {
                detectVerticalDragGestures { _, dragAmount ->
                    if (kotlin.math.abs(dragAmount) >= 8f) onBottomNavToggle()
                }
            }
    ) {
        var modeName by rememberSaveable(sessionKey) { mutableStateOf<String?>(null) }
        val mode = CreationMode.entries.firstOrNull { it.name == modeName }
        val selection = rememberSaveable(sessionKey, modeName, saver = CreationSelection.Saver) { CreationSelection() }
        val creationLead = mode?.let { stringResource(it.lead) }
        val extras = mode?.let { creationExtras(it, selection) }.orEmpty()
        val readyWords = mode?.let { templateWords(it, selection) }
        // The mode ends once its request is accepted; a rejected send keeps every chip.
        val sendWithMode: (String, () -> Unit) -> Unit = { text, accepted ->
            val words = text.ifBlank { readyWords.orEmpty() }
            if (creationLead == null || !CreationRequest.applies(words)) {
                onSend(text, accepted)
            } else {
                val wanted = com.airi.assistant.ai.CapabilityIntentDetector.Capability.PRESENTATION_GENERATE
                    .takeIf { mode == CreationMode.SLIDES }
                onSend(CreationRequest.compose(creationLead, words, extras, wanted)) {
                    modeName = null
                    accepted()
                }
            }
        }
        if (mode != null) {
            CreationModeDrawer(
                mode = mode,
                selection = selection,
                draftBlank = draftText.isBlank(),
                onPrefill = onPrefillInput,
                onClose = { modeName = null },
            )
        } else if (bottomNavVisible && !hasUserSentMessage && toolbarDismissed) {
            // Closing the shortcuts must stay reversible: leave one small handle behind.
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                ShortcutChip(
                    label = stringResource(R.string.input_show_shortcuts),
                    icon = Icons.Outlined.AutoAwesome,
                    onClick = { toolbarDismissed = false },
                )
            }
        } else if (bottomNavVisible && !hasUserSentMessage) {
            CreationModePicker(onSelect = { modeName = it.name })
            InputActionToolbar(
                isPlanModeActive  = isPlanModeActive,
                onPlanModeToggle  = onPlanModeToggle,
                onOpenToolPicker  = onOpenToolPicker,
            onOpenSkillPicker = onOpenSkillPicker,
            onOpenPromptBuilder = onOpenPromptBuilder,
                activeToolCount   = activeToolCount,
                activeSkillCount  = activeSkillCount,
                isGenerating      = isGenerating,
                onWebClick        = onWebClick,
                onCodeClick       = onCodeClick,
                onTakePhoto       = onTakePhoto,
                onPickFile        = onPickFile,
                onDismiss         = { toolbarDismissed = true }
            )
        }
        AiriChatInputBar(
            modelState              = modelState,
            isGenerating            = isGenerating,
            isDispatchingAttachment = isDispatchingAttachment,
            isLongTextConversionInFlight = isLongTextConversionInFlight,
            voiceInput              = voiceInput,
            voicePartial            = voicePartial,
            voiceState              = voiceState,
            isVadInterrupting       = isVadInterrupting,
            liveChatActive          = liveChatActive,
            voicePreparing          = voicePreparing,
            voiceLevel              = voiceLevel,
            onEndVoice              = onEndVoice,
            smartReplies            = smartReplies,
            onSend                  = sendWithMode,
            modePlaceholder         = mode?.let {
                stringResource(if (readyWords == null) it.placeholder else R.string.creation_ready_placeholder)
            },
            modeReady               = readyWords != null,
            onOpenCreationMode      = { modeName = it },
            onCancel                = onCancel,
            onSmartReply            = onSmartReply,
            onSmartReplyEdit        = onSmartReplyEdit,
            onSmartReplyDismiss     = onSmartReplyDismiss,
                        onPickImage             = onPickImage,
            onPickVideo             = onPickVideo,
            onPickText              = onPickText,
            onPickFile              = onPickFile,
            onPickRecentFile        = onPickRecentFile,
            onTakePhoto             = onTakePhoto,
            onMicClick              = onMicClick,
            onVoiceChatClick        = onVoiceChatClick,
            onVoiceConsumed         = onVoiceConsumed,
            onOpenModels            = onOpenModels,
            onNavigate              = onNavigate,
            onStageFile             = onStageFile,
            draftText                = draftText,
            onDraftTextChanged       = onDraftTextChanged,
            externalInputText       = externalInputText,
            onExternalInputConsumed = onExternalInputConsumed,
            onUserStartedTyping     = onUserStartedTyping,
            onFocusChanged          = { hasFocus = it },
            skillSuggestions         = skillSuggestions,
            knowledgeSuggestions     = knowledgeSuggestions,
            onSkillQueryChanged      = onSkillQueryChanged,
            onKnowledgeQueryChanged  = onKnowledgeQueryChanged,
            attachments             = attachments,
            onRemoveAttachment      = onRemoveAttachment,
            onDropFiles              = onDropFiles
            ,imageInputEnabled      = imageInputEnabled
            ,agentTaskLabel        = agentTaskLabel
            ,agentCompletedSteps   = agentCompletedSteps
            ,agentTotalSteps       = agentTotalSteps
            ,agentTaskCompleted    = agentTaskCompleted
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            IconButton(
                onClick = onBottomNavToggle,
                modifier = Modifier.semantics {
                    contentDescription = bottomNavDescription
                    role = Role.Button
                }
            ) {
                Icon(
                    imageVector = if (bottomNavVisible) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp,
                    contentDescription = null,
                    tint = AiriTheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun DockedTaskPill(
    label: String,
    completedSteps: Int,
    totalSteps: Int,
    isWorking: Boolean,
) {
    val safeTotal = totalSteps.coerceAtLeast(1)
    val safeCompleted = completedSteps.coerceIn(0, safeTotal)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        color = AiriTheme.surfaceVariant.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, CosmicAccent.copy(alpha = 0.22f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isWorking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = CosmicAccent,
                    strokeWidth = 2.dp,
                )
            } else {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = SemanticSuccess, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label.ifBlank {
                        stringResource(if (isWorking) R.string.agent_docked_working else R.string.agent_docked_completed)
                    },
                    color = AiriTheme.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.agent_docked_steps, safeCompleted, safeTotal),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 10.sp,
                )
            }
            Icon(Icons.Outlined.ExpandLess, contentDescription = null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}
// Toolbar composable
@Composable
private fun InputActionToolbar(
    isPlanModeActive:  Boolean,
    onPlanModeToggle:  () -> Unit,
    onOpenToolPicker:  () -> Unit,
    onOpenSkillPicker: () -> Unit,
    onOpenPromptBuilder: () -> Unit = {},
    activeToolCount:   Int,
    activeSkillCount:  Int,
    isGenerating:      Boolean,
    onWebClick:        () -> Unit,
    onCodeClick:       () -> Unit,
    // Attachment shortcuts
    onTakePhoto:       () -> Unit = {},
    onPickFile:        () -> Unit = {},
    onDismiss:         () -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val scroll = rememberScrollState()
        Row(
            modifier = Modifier.weight(1f).fadingEdges(scroll).horizontalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
        // Plan Mode toggle
        PlanModeChip(isActive = isPlanModeActive, onClick = onPlanModeToggle)

        // Tool Picker
        ShortcutChip(
            label      = if (activeToolCount > 0) stringResource(R.string.input_tools_count, activeToolCount) else stringResource(R.string.input_tools),
            icon = Icons.Outlined.Build,
            onClick    = onOpenToolPicker
        )

        // Skill Picker
        ShortcutChip(
            label      = if (activeSkillCount > 0) stringResource(R.string.input_skills_count, activeSkillCount) else stringResource(R.string.input_skills),
            icon = Icons.Outlined.AutoAwesome,
            onClick    = onOpenSkillPicker
        )

        ShortcutChip(
            label      = stringResource(R.string.prompt_builder_shortcut),
            icon = Icons.Outlined.EditNote,
            onClick    = onOpenPromptBuilder
        )

        ShortcutChip(label = stringResource(R.string.input_web), icon = Icons.Outlined.Language, onClick = onWebClick)
        ShortcutChip(label = stringResource(R.string.input_code), icon = Icons.Outlined.Code, onClick = onCodeClick)

        // Divider
        Box(Modifier.size(4.dp).clip(AIRIShapes.pill).background(AiriTheme.outline))

        // Attachment shortcuts
        ShortcutChip(
            label = stringResource(R.string.attach_camera),
            icon = Icons.Outlined.PhotoCamera,
            onClick = onTakePhoto
        )

        ShortcutChip(
            label = stringResource(R.string.attach_files),
            icon = Icons.Outlined.AttachFile,
            onClick = onPickFile
        )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Outlined.Close, stringResource(R.string.cancel), tint = AiriTheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlanModeChip(isActive: Boolean, onClick: () -> Unit) {
    ShortcutChip(
        label = stringResource(if (isActive) R.string.input_plan_active else R.string.input_plan),
        icon = Icons.Outlined.Checklist,
        onClick = onClick,
        isActive = isActive,
        modifier = Modifier.semantics { selected = isActive },
    )
}

/** Echoes the user bubble's tight corner: a shortcut is a message about to be written. */
internal val AiriTightShape =
    RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 5.dp, bottomEnd = 18.dp)

@Composable
internal fun ShortcutChip(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isActive: Boolean = false,
) {
    val content = if (isActive) AiriTheme.colorScheme.surface else AiriTheme.onSurface
    // Surface(onClick) keeps a 48dp touch target around the lighter 40dp chip.
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = AiriTightShape,
        color = if (isActive) AiriTheme.onSurface else AiriTheme.onSurface.copy(alpha = 0.06f),
    ) {
        Row(
            modifier = Modifier.heightIn(min = 40.dp).padding(start = 6.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier.size(28.dp).clip(AIRIShapes.pill).background(content.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
            }
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = content, maxLines = 1)
        }
    }
}

/** Fades whichever side still has chips to scroll to, so they never end in a hard cut. */
@Composable
internal fun Modifier.fadingEdges(scroll: ScrollState): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
        drawContent()
        val fade = 28.dp.toPx()
        val left = if (rtl) scroll.canScrollForward else scroll.canScrollBackward
        val right = if (rtl) scroll.canScrollBackward else scroll.canScrollForward
        if (left) drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, fade),
            blendMode = BlendMode.DstIn,
        )
        if (right) drawRect(
            Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - fade, size.width),
            blendMode = BlendMode.DstIn,
        )
    }
}
