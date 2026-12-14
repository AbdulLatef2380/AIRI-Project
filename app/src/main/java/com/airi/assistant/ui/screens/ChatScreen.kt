package com.airi.assistant.ui.screens

import android.Manifest
import android.app.Activity
import android.animation.ValueAnimator
import android.content.Context
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.WindowInsets
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Size as AndroidSize
import android.media.projection.MediaProjectionManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.DisposableEffect
import com.airi.assistant.voice.VoskEngine
import com.airi.assistant.voice.VoskModelManager
import com.airi.assistant.voice.VoicePreferencesStore
import android.util.Log
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.material3.Divider
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.airi.assistant.R
import com.airi.assistant.core.ExecutionStatusBus
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.attachments.ComposerTextFileStore
import com.airi.assistant.WakeWordDispatcher
import com.airi.assistant.analytics.AnalyticsService
import com.airi.assistant.core.VoiceManager
import com.airi.assistant.domain.retention.RetentionManager
import com.airi.assistant.domain.experiment.ExperimentManager
import com.airi.assistant.domain.LongTextAttachmentPolicy
import com.airi.assistant.ui.AiriRoute
import com.airi.assistant.ui.theme.*
import com.airi.core.attachments.AttachmentPolicy
import com.airi.assistant.domain.ChatAttachment
import androidx.compose.foundation.lazy.LazyRow
import com.airi.assistant.util.ChatExporter
import com.airi.assistant.ui.viewmodel.AgentState
import com.airi.assistant.ui.viewmodel.AgentMode
import com.airi.assistant.ui.viewmodel.AttachmentDispatchFailurePresentation
import com.airi.assistant.ai.smartreply.SmartReply
import com.airi.assistant.ui.viewmodel.ChatInputSuggestion
import com.airi.assistant.ui.viewmodel.ChatMessage
import com.airi.assistant.ui.viewmodel.ChatMainAction
import com.airi.assistant.ui.viewmodel.ChatMainActionPolicy
import com.airi.assistant.ui.viewmodel.ChatViewModel
import com.airi.assistant.ui.viewmodel.ExecutionErrorProjection
import com.airi.assistant.ui.viewmodel.ExecutionFailureStage
import com.airi.assistant.ui.viewmodel.ExecutionStage
import com.airi.assistant.ui.viewmodel.FinalAnswerUiState
import com.airi.assistant.execution.privacy.PrivacyGuard
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.airi.assistant.ui.viewmodel.ModelUiState
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.ui.activity.TaskInfoBottomSheet
import com.airi.assistant.ui.activity.TaskInfoMenu
import com.airi.assistant.ui.activity.TaskInfoSnapshot
import com.airi.assistant.ui.activity.taskActivityMetrics
import com.airi.assistant.ui.activity.AgentActivityBus
import com.airi.assistant.auth.identity.BiometricGatekeeper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.airi.assistant.ui.text.BidiAwareMarkdownRenderer
import com.airi.assistant.ui.text.ContentAwareMessageRenderer
import com.airi.assistant.ui.text.AdaptiveContentPolicy
import com.airi.assistant.ui.text.ContentTarget
import com.airi.assistant.ui.text.ContentPlatformActions
import com.airi.assistant.ui.text.ContentUnitAction
import com.airi.assistant.ui.text.AssistantLink
import com.airi.assistant.ui.text.canPerform
import com.airi.assistant.ui.text.AssistantToolOutput
import com.airi.assistant.ui.text.AssistantConversationContext
import com.airi.assistant.ui.text.ArtifactReferenceResolver
import com.airi.assistant.ui.text.LongResponseCollapsePolicy
import com.airi.assistant.ui.text.CurrentTurnContextResolver
import com.airi.assistant.ui.text.ResponseTurnMessageEvidence
import com.airi.assistant.ui.trace.InlineExecutionTrace
import com.airi.assistant.ui.components.ThinkingAnimation
import com.airi.assistant.ui.components.AgentFileCards
import com.airi.assistant.ui.components.ArtifactReferenceCards
import com.airi.assistant.ui.components.UnifiedAttachmentCollection
import com.airi.assistant.ui.components.UnifiedAttachmentItemCollection
import com.airi.assistant.ui.components.toAttachmentPresentationItem
import com.airi.assistant.ui.components.deduplicateAttachmentPresentationItems
import com.airi.assistant.ui.components.mergeLegacyImagePreviewIntoManifest
import com.airi.assistant.agent.loop.tool.AgentFileCard
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent

private fun ChatMessage.toResponseTurnEvidence(): ResponseTurnMessageEvidence = ResponseTurnMessageEvidence(
    id = id,
    isUser = isUser,
    text = text,
    taskUnderstanding = taskUnderstanding,
    hasAttachments = attachments.isNotEmpty() || attachmentManifestItems.isNotEmpty() || fileCards.isNotEmpty(),
    hasToolOutputs = toolOutputs.isNotEmpty(),
    hasRemoteSources = execOrigin != com.airi.assistant.execution.ExecOrigin.NONE || !executionSource.isNullOrBlank(),
    hasSkillsOrConnectors = !agentTag.isNullOrBlank(),
    hasFiles = fileCards.isNotEmpty() || attachmentManifestItems.any { it.kind == com.airi.assistant.ui.components.AttachmentPresentationKind.FILE || it.kind == com.airi.assistant.ui.components.AttachmentPresentationKind.DOCUMENT } || attachments.any { it.kind == ChatAttachment.Kind.FILE },
    hasImages = imageUri != null || attachments.any { it.kind == ChatAttachment.Kind.IMAGE || it.kind == ChatAttachment.Kind.CAMERA },
    hasAudio = voiceRecordingPath != null,
    hasVideo = attachmentManifestItems.any { it.kind == com.airi.assistant.ui.components.AttachmentPresentationKind.VIDEO } || attachments.any { it.kind == ChatAttachment.Kind.VIDEO },
)

enum class VoiceSessionState { IDLE, LISTENING, PROCESSING, SPEAKING }

private data class AttachmentMetadata(
    val displayName: String,
    val mimeType: String?,
    val sizeBytes: Long?
)

private fun resolveAttachmentMetadata(
    context: android.content.Context,
    uri: Uri,
    fallbackName: String
): AttachmentMetadata {
    val values = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            val name = nameIndex.takeIf { it >= 0 }?.let(cursor::getString)
            val size = sizeIndex.takeIf { it >= 0 }?.let(cursor::getLong)?.takeIf { it >= 0L }
            name to size
        }
    }.getOrNull()
    val resolvedMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        ?.substringBefore(';')
        ?.takeIf { it.isNotBlank() }
        ?: android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(values?.first?.substringAfterLast('.', "")?.lowercase())
    return AttachmentMetadata(
        displayName = AttachmentPolicy.normalizedDisplayName(values?.first ?: fallbackName),
        mimeType = resolvedMime,
        sizeBytes = values?.second
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onChatActiveChanged: (Boolean) -> Unit = {},
    bottomNavVisible: Boolean = false,
    onBottomNavToggle: () -> Unit = {},
    onNavigate: (String) -> Unit = {},
    onLogout: () -> Unit = {}
) {
    val context       = LocalContext.current
    val profilePreferences = remember {
        context.getSharedPreferences("airi_profile", Context.MODE_PRIVATE)
    }
    var profileDisplayName by remember {
        mutableStateOf(profilePreferences.getString("display_name", "").orEmpty())
    }
    DisposableEffect(profilePreferences) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "display_name") {
                profileDisplayName = profilePreferences.getString("display_name", "").orEmpty()
            }
        }
        profilePreferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { profilePreferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val scope         = rememberCoroutineScope()
    val messages      by viewModel.messages.collectAsStateWithLifecycle()
    val agentState    by viewModel.agentState.collectAsStateWithLifecycle()
    val generationStoppedNotice by viewModel.generationStoppedNotice.collectAsStateWithLifecycle()
    val generationStoppedReplyToMessageId by viewModel.generationStoppedReplyToMessageId.collectAsStateWithLifecycle()
    // Audit 5.4: kept as State holders and read inside derivedStateOf / list items, so a burst of
    // agent events does not recompose the top bar, composer and the rest of the screen.
    val agentActivityState = AgentActivityBus.recentEvents.collectAsStateWithLifecycle()
    val lastExecutionError by viewModel.lastExecutionError.collectAsStateWithLifecycle()
    val modelState    by viewModel.modelState.collectAsStateWithLifecycle()
    val voiceCapability by viewModel.voiceCapability.collectAsStateWithLifecycle()
    val capabilityDescriptor = remember(modelState) { viewModel.currentCapabilityDescriptor() }
    val agentMode     by viewModel.agentMode.collectAsStateWithLifecycle()
    val smartReplies  by viewModel.smartReplies.collectAsStateWithLifecycle()
    val attachmentDispatchInFlight by viewModel.attachmentDispatchInFlight.collectAsStateWithLifecycle()
    val longTextConversionInFlight by viewModel.longTextConversionInFlight.collectAsStateWithLifecycle()
    val dailyCreditsRemaining  by viewModel.dailyCreditsRemaining.collectAsStateWithLifecycle()
    val isProPlan = remember { ServiceLocator.subscriptionManager.isPro() }
    // : real-time network state — drives offline banner
    val isOnline      by viewModel.isOnline.collectAsStateWithLifecycle()
    // LiveVoiceService — voice mode state
    val voiceModeActive    by viewModel.voiceModeActive.collectAsStateWithLifecycle()
    val snackbarHost  = remember { SnackbarHostState() }
    val paywallTrigger        by viewModel.paywallTrigger.collectAsStateWithLifecycle()
    val upgradePrompt         by viewModel.upgradePrompt.collectAsStateWithLifecycle()
    val contextResetWarning   by viewModel.contextResetWarning.collectAsStateWithLifecycle()
    val isSummarizing         by viewModel.isSummarizing.collectAsStateWithLifecycle()
    val pendingSummary        by viewModel.pendingSummary.collectAsStateWithLifecycle()
    val currentSessionId      by viewModel.currentSessionId.collectAsStateWithLifecycle()
    val messageFocus          by viewModel.messageFocus.collectAsStateWithLifecycle()
    val sessionLoadState      by viewModel.sessionLoadState.collectAsStateWithLifecycle()
    val favoriteSessionIds    by viewModel.favoriteSessionIds.collectAsStateWithLifecycle()
    val composerDrafts        by viewModel.composerDrafts.collectAsStateWithLifecycle()
    val currentComposerDraft = composerDrafts[currentSessionId]
    // Audit 5.4: only the active session is needed here; the history panel collects the full list itself.
    val currentSession by remember(viewModel) {
        kotlinx.coroutines.flow.combine(viewModel.sessions, viewModel.currentSessionId) { all, id ->
            all.firstOrNull { it.id == id }
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val generationBelongsToCurrentSession = agentState.isWorking &&
        (agentState.sessionId.isBlank() || agentState.sessionId == currentSessionId)
    val visibleExecutionError = lastExecutionError?.takeIf {
        it.sessionId.isNullOrBlank() || it.sessionId == currentSessionId
    }
    var showChatSearch by rememberSaveable { mutableStateOf(false) }
    var chatSearchQuery by rememberSaveable { mutableStateOf("") }
    val filteredChatMessages = remember(messages, chatSearchQuery) {
        val query = chatSearchQuery.trim()
        if (query.isBlank()) messages
        else messages.filter { it.text.contains(query, ignoreCase = true) }
    }
    // AgentState is intentionally cleared after a run. The completed assistant
    // message is the durable UI owner of the final trace, so TaskInfo must fall
    // back to it instead of showing zero metrics after finishGeneration().
    val latestCompletedExecutionId = remember(messages) {
        messages.asReversed()
            .firstOrNull { !it.isUser && !it.executionTraceId.isNullOrBlank() }
            ?.executionTraceId
    }

    val sessionActions = ChatSessionActionPolicy.availability(
        hasPersistedSession = currentSession?.id == currentSessionId,
        sessionId = currentSessionId,
        messageCount = maxOf(currentSession?.messageCount ?: 0, messages.size),
        title = currentSession?.title.orEmpty(),
    )
    var skillSuggestions by remember { mutableStateOf<List<ChatInputSuggestion>>(emptyList()) }
    var knowledgeSuggestions by remember { mutableStateOf<List<ChatInputSuggestion>>(emptyList()) }
    var knowledgeSearchVersion by remember { mutableStateOf(0) }

    // Chat is "active" when there are messages or the AI is responding
    val chatIsActive = messages.isNotEmpty() || generationBelongsToCurrentSession
    val hasUserMessages = messages.any { it.isUser }
    LaunchedEffect(chatIsActive) { onChatActiveChanged(chatIsActive) }
    // ChatScreen is the correct collection site because it has access to
    // FragmentActivity via LocalContext — ViewModels must never hold Activity refs.
    val activity = context as? FragmentActivity
    LaunchedEffect(Unit) {
        if (activity == null) return@LaunchedEffect
        viewModel.biometricRequest.collect { request ->
            val availability = BiometricGatekeeper.checkAvailability(activity)
            if (availability == BiometricGatekeeper.Availability.NOT_ENROLLED) {
                // Device has no biometric enrolled — gate cannot proceed.
                // Show snackbar prompting the user to enrol in Settings.
                snackbarHost.showSnackbar(context.getString(R.string.chat_biometric_enroll_hint))
                return@collect
            }
            val passed = BiometricGatekeeper.authenticate(
                activity = activity,
                title    = context.getString(R.string.chat_biometric_confirm_title),
                subtitle = context.getString(R.string.chat_biometric_confirm_subtitle)
            )
            if (passed) viewModel.onBiometricSuccess(request)
        }
    }

    LaunchedEffect(paywallTrigger) {
        if (paywallTrigger) {
            viewModel.clearPaywallTrigger()
            onNavigate(AiriRoute.PAYWALL)
        }
    }

    // P1-10: a connector tool that needs authorization offers a one-tap path to that connector.
    LaunchedEffect(Unit) {
        com.airi.assistant.domain.event.EventBus.events.collect { event ->
            if (event is com.airi.assistant.domain.event.AppEvent.ConnectorAuthorizationRequired) {
                val result = snackbarHost.showSnackbar(
                    message = context.getString(R.string.chat_connector_authorization_needed),
                    actionLabel = context.getString(R.string.connector_action_continue_setup),
                    withDismissAction = true,
                    duration = SnackbarDuration.Long
                )
                if (result == SnackbarResult.ActionPerformed) {
                    onNavigate(AiriRoute.connectorDetails(event.connectorId))
                }
            }
        }
    }

    LaunchedEffect(upgradePrompt) {
        val prompt = upgradePrompt ?: return@LaunchedEffect
        val result = snackbarHost.showSnackbar(
            message = prompt.message,
            actionLabel = context.getString(R.string.plan_upgrade_pro),
            withDismissAction = true,
            duration = SnackbarDuration.Short
        )
        viewModel.clearUpgradePrompt()
        if (result == SnackbarResult.ActionPerformed) {
            AnalyticsService.upgradeClick()
            onNavigate(AiriRoute.PAYWALL)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.generationNotice.collect { messageResId ->
            snackbarHost.showSnackbar(
                message = context.getString(messageResId),
                duration = SnackbarDuration.Short,
            )
        }
    }

    LaunchedEffect(contextResetWarning) {
        val warning = contextResetWarning ?: return@LaunchedEffect
        // : Context-reset is an implementation detail — removed from user-facing snackbar.
        // Log to AuditRepository for DeveloperCenter visibility. Debug builds retain a subtle chip.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                com.airi.assistant.core.ServiceLocator.auditRepository.info(
                    "CONTEXT_RESET",
                    "KV cache overflow — context window compressed: $warning"
                )
            }
        }
        // In debug builds only: show a brief non-intrusive snackbar so devs can still see it
        if (DebugOverlayPolicy.shouldShowDiagnostics(com.airi.assistant.BuildConfig.DEBUG, viewModel.isDebugModeEnabled())) {
            snackbarHost.showSnackbar(
                message  = context.getString(R.string.chat_debug_context_compressed),
                duration = androidx.compose.material3.SnackbarDuration.Short
            )
        }
        viewModel.acknowledgeContextReset()
    }

    LaunchedEffect(Unit) {
        if (RetentionManager.shouldShowReEngagement()) {
            snackbarHost.showSnackbar(
                message  = RetentionManager.getReEngagementMessage(),
                duration = SnackbarDuration.Short
            )
        }
    }

    var showMenu            by remember { mutableStateOf(false) }
    LaunchedEffect(hasUserMessages) {
        if (!hasUserMessages) showMenu = false
    }
    var showGenSettings     by remember { mutableStateOf(false) }
    var showModelPicker     by remember { mutableStateOf(false) }
    var pendingCloudAttachmentDispatch by remember { mutableStateOf<(() -> Unit)?>(null) }
    var cloudAttachmentNames by remember { mutableStateOf("") }
    var cloudAttachmentProvider by remember { mutableStateOf("") }
    var cloudAttachmentProviderKey by remember { mutableStateOf<CloudProvider?>(null) }
    var rememberCloudAttachmentConsent by remember { mutableStateOf(false) }
    val isPlanModeActive    by viewModel.isPlanModeActive.collectAsStateWithLifecycle()
    val activeSkillCount    by viewModel.activeSkillCount.collectAsStateWithLifecycle()
    var voiceInput          by remember { mutableStateOf("") }
    var voiceChatInput      by remember { mutableStateOf("") }
    var partialVoiceInput   by remember { mutableStateOf("") }
    var voiceState          by remember { mutableStateOf(VoiceSessionState.IDLE) }
    var showWakeActionSheet by remember { mutableStateOf(false) }

    // /C04: AgentPlanViewModel for ModalBottomSheet control
    val agentPlanViewModel: com.airi.assistant.ui.plan.AgentPlanViewModel =
        androidx.lifecycle.viewmodel.compose.viewModel()
    LaunchedEffect(currentSessionId) {
        agentPlanViewModel.setContext(
            com.airi.assistant.ui.plan.PlanContext(
                sessionId = currentSessionId,
                projectId = ServiceLocator.workspaceRuntime.activeSession.value?.sessionId.orEmpty()
            )
        )
    }
    val isPanelVisible by agentPlanViewModel.isVisible.collectAsStateWithLifecycle()
    val showPanel      by agentPlanViewModel.showPanel.collectAsStateWithLifecycle()
    val executionTraceState = ExecutionStatusBus.trace.collectAsStateWithLifecycle()

    LaunchedEffect(voiceState) {
        viewModel.updateVoiceState(voiceState.name)
    }

    val wakeCounter by WakeWordDispatcher.counter

    val voskEngineHolder = remember { mutableStateOf<VoskEngine?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            voskEngineHolder.value?.release()
            voskEngineHolder.value = null
        }
    }

    fun stopInAppStt() {
        voskEngineHolder.value?.stop()
    }

    fun startInAppStt(autoSend: Boolean) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voiceState = VoiceSessionState.IDLE
            scope.launch { snackbarHost.showSnackbar(context.getString(R.string.microphone_permission_required)) }
            return
        }
        if (!VoskModelManager.isReady(context)) {
            voiceState = VoiceSessionState.IDLE
            // Route to Voice Settings so user can download a model in one tap
            // instead of hitting a dead-end snackbar with no action path.
            onNavigate(AiriRoute.VOICE_SETTINGS)
            return
        }
        voskEngineHolder.value?.release()
        voskEngineHolder.value = null
        scope.launch {
            val model = VoskModelManager.loadActiveModel(context)
            if (model == null) {
                voiceState = VoiceSessionState.IDLE
                snackbarHost.showSnackbar(context.getString(R.string.voice_model_load_failed))
                return@launch
            }
            val engine = VoskEngine(context, model)
            voskEngineHolder.value = engine
            partialVoiceInput = ""
            voiceState = VoiceSessionState.LISTENING
            engine.start(
                scope     = this,
                onPartial = { partial ->
                    partialVoiceInput = partial
                },
                onFinal   = { spoken ->
                    partialVoiceInput = ""
                    voskEngineHolder.value?.release()
                    voskEngineHolder.value = null
                    if (spoken.isNotBlank()) {
                        if (autoSend) {
                            voiceState     = VoiceSessionState.PROCESSING
                            voiceChatInput = spoken
                        } else {
                            voiceState = VoiceSessionState.IDLE
                            voiceInput = spoken
                        }
                    } else {
                        voiceState = VoiceSessionState.IDLE
                    }
                },
                onError = { _ ->
                    partialVoiceInput = ""
                    voskEngineHolder.value?.release()
                    voskEngineHolder.value = null
                    voiceState = VoiceSessionState.IDLE
                    scope.launch { snackbarHost.showSnackbar(context.getString(R.string.speech_recognition_unavailable)) }
                }
            )
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startInAppStt(autoSend = false)
        else {
            voiceState = VoiceSessionState.IDLE
            val isPermanentlyDenied = context is Activity &&
                !context.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            scope.launch {
                snackbarHost.showSnackbar(
                    if (isPermanentlyDenied) context.getString(R.string.mic_blocked_settings)
                    else context.getString(R.string.microphone_permission_required)
                )
            }
        }
    }

    val voiceChatPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startInAppStt(autoSend = true)
        else {
            voiceState = VoiceSessionState.IDLE
            scope.launch { snackbarHost.showSnackbar(context.getString(R.string.microphone_permission_required)) }
        }
    }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            scope.launch { snackbarHost.showSnackbar(context.getString(R.string.screen_share_started)) }
        }
    }

    LaunchedEffect(wakeCounter) {
        if (wakeCounter > 0) showWakeActionSheet = true
    }

    if (showWakeActionSheet) {
        WakeActionSheet(
            onDismiss = { showWakeActionSheet = false },
            onChat = {
                showWakeActionSheet = false
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    startInAppStt(autoSend = true)
                } else {
                    voiceChatPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onShareScreen = {
                showWakeActionSheet = false
                val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
            }
        )
    }

    val voiceStateRef = remember { mutableStateOf(VoiceSessionState.IDLE) }
    val liveChatActiveRef = remember { mutableStateOf(false) }
    val voiceLoopRearmTick = remember { mutableStateOf(0) }
    val vadInterruptedTick = remember { mutableStateOf(0) }
    val isVadInterrupting  = remember { mutableStateOf(false) }

    val voiceManager = remember {
        VoiceManager(context, object : VoiceManager.VoiceListener {
            override fun onWakeWordDetected() {}
            override fun onSpeechResult(text: String) {}
            override fun onError(error: String) {
                scope.launch { snackbarHost.showSnackbar(context.userFacingVoiceError(error)) }
                if (liveChatActiveRef.value) liveChatActiveRef.value = false
            }
            override fun onSpeakingStarted() { voiceStateRef.value = VoiceSessionState.SPEAKING }
            override fun onSpeakingDone() {
                voiceStateRef.value = VoiceSessionState.IDLE
                if (liveChatActiveRef.value) voiceLoopRearmTick.value = voiceLoopRearmTick.value + 1
            }
            override fun onVadInterrupted() {
                isVadInterrupting.value = true
                voiceStateRef.value = VoiceSessionState.LISTENING
                vadInterruptedTick.value = vadInterruptedTick.value + 1
            }
        })
    }
    DisposableEffect(Unit) { onDispose { voiceManager.destroy() } }

    val exportChatLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        uri?.let { ChatExporter.exportToUri(context, it, messages, "text/markdown") }
    }

    var speakNextResponse  by rememberSaveable { mutableStateOf(false) }
    var lastSpokenMsgId    by rememberSaveable { mutableStateOf(-1L) }
    var ttsStreamingActive by rememberSaveable { mutableStateOf(false) }
    var lastTtsStreamLen   by rememberSaveable { mutableStateOf(0) }

    @Suppress("DEPRECATION")
    val _lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(_lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                voiceManager.stopVadIfRunning()
                stopInAppStt()
                isVadInterrupting.value = false
                voiceStateRef.value = VoiceSessionState.IDLE
                voiceState = VoiceSessionState.IDLE
                if (liveChatActiveRef.value) liveChatActiveRef.value = false
            }
        }
        _lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { _lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(vadInterruptedTick.value) {
        if (vadInterruptedTick.value > 0) {
            voiceState = VoiceSessionState.LISTENING
            val autoSend = liveChatActiveRef.value || speakNextResponse
            speakNextResponse = false
            ttsStreamingActive = false
            lastTtsStreamLen = 0
            if (!agentState.isWorking) {
                isVadInterrupting.value = false
                startInAppStt(autoSend = autoSend)
            } else {
                viewModel.cancelGeneration()
                kotlinx.coroutines.delay(100)
                isVadInterrupting.value = false
                if (!agentState.isWorking) startInAppStt(autoSend = autoSend)
            }
        }
    }

    LaunchedEffect(voiceLoopRearmTick.value) {
        if (voiceLoopRearmTick.value > 0 && liveChatActiveRef.value &&
            (modelState.isModelReady || modelState.isCloudReady) && !agentState.isWorking) {
            kotlinx.coroutines.delay(350)
            if (liveChatActiveRef.value && !agentState.isWorking) startInAppStt(autoSend = true)
        }
    }

    LaunchedEffect(voiceStateRef.value) {
        val ttsState = voiceStateRef.value
        if (ttsState == VoiceSessionState.SPEAKING || ttsState == VoiceSessionState.IDLE) {
            if (voiceState != VoiceSessionState.LISTENING && voiceState != VoiceSessionState.PROCESSING) {
                voiceState = ttsState
            }
        }
    }

    LaunchedEffect(voiceState) {
        if (voiceState == VoiceSessionState.LISTENING) {
            kotlinx.coroutines.delay(7_000L)
            if (voiceState == VoiceSessionState.LISTENING) {
                stopInAppStt()
                voiceState = VoiceSessionState.IDLE
            }
        }
    }

    val voicePrefs by VoicePreferencesStore.snapshotFlow.collectAsStateWithLifecycle()
    LaunchedEffect(voiceChatInput) {
        val input = voiceChatInput
        if (input.isNotBlank() && (modelState.isModelReady || modelState.isCloudReady) && !agentState.isWorking) {
            voiceChatInput = ""
            voiceState = VoiceSessionState.IDLE
            viewModel.sendMessage(input)
            if (liveChatActiveRef.value || voicePrefs?.voiceEnabled == true) {
                speakNextResponse = true
            }
        }
    }

    LaunchedEffect(agentState.isWorking) {
        if (speakNextResponse && !agentState.isWorking) {
            val lastMsg = messages.lastOrNull { !it.isUser }
            if (lastMsg != null && lastMsg.id != lastSpokenMsgId) {
                lastSpokenMsgId = lastMsg.id
                speakNextResponse = false
                voiceState = VoiceSessionState.SPEAKING
                if (ttsStreamingActive) {
                    voiceManager.ttsStreamFlush()
                    ttsStreamingActive = false
                } else {
                    voiceManager.speak(lastMsg.text)
                }
            }
        }
    }

    LaunchedEffect(speakNextResponse, agentState.isWorking) {
        viewModel.streamingText.collect { current ->
            if (!speakNextResponse) {
                if (ttsStreamingActive) { voiceManager.ttsStreamFlush(); ttsStreamingActive = false }
                lastTtsStreamLen = 0; return@collect
            }
            val isPlaceholder = current.isBlank() || current == "Thinking..." || current == "Analyzing image..."
            if (isPlaceholder) {
                if (ttsStreamingActive) { voiceManager.ttsStreamFlush(); ttsStreamingActive = false }
                lastTtsStreamLen = 0; return@collect
            }
            if (current.length < lastTtsStreamLen) { voiceManager.ttsStreamReset(); ttsStreamingActive = true; lastTtsStreamLen = 0 }
            if (!ttsStreamingActive) { voiceManager.ttsStreamReset(); ttsStreamingActive = true }
            if (current.length > lastTtsStreamLen) {
                val delta = current.substring(lastTtsStreamLen)
                voiceManager.ttsStreamAppend(delta)
                lastTtsStreamLen = current.length
            }
        }
    }

    val pendingAttachments = currentComposerDraft?.attachments.orEmpty()
    val recentAttachmentPrefs = remember {
        context.getSharedPreferences("airi_recent_attachment", android.content.Context.MODE_PRIVATE)
    }
    var recentFileUri by remember {
        mutableStateOf(recentAttachmentPrefs.getString("uri", null))
    }

    fun addAttachment(att: ChatAttachment): Boolean {
        if (pendingAttachments.any { existing ->
                AttachmentPolicy.isSameSource(existing.uri?.toString(), att.uri?.toString())
            }) {
            scope.launch { snackbarHost.showSnackbar(context.getString(R.string.attachment_already_added)) }
            return false
        }
        if (pendingAttachments.size >= AttachmentPolicy.MAX_ATTACHMENTS_PER_MESSAGE) {
            scope.launch { snackbarHost.showSnackbar(context.getString(R.string.attachment_limit_reached)) }
            return false
        }
        return when (AttachmentPolicy.validateSize(att.sizeBytes, att.contentType)) {
            AttachmentPolicy.ValidationResult.Accepted -> {
                viewModel.updateComposerAttachments(pendingAttachments + att)
                true
            }
            AttachmentPolicy.ValidationResult.TooLarge -> {
                scope.launch { snackbarHost.showSnackbar(context.getString(R.string.attachment_too_large)) }
                false
            }
            AttachmentPolicy.ValidationResult.TextTooLarge -> {
                scope.launch { snackbarHost.showSnackbar(context.getString(R.string.text_attachment_too_large)) }
                false
            }
        }
    }
    fun removeAttachment(id: String) {
        pendingAttachments.firstOrNull { it.id == id || it.uid == id }
            ?.uri
            ?.let { ComposerTextFileStore.discardIfOwned(context, it) }
        viewModel.updateComposerAttachments(pendingAttachments.filterNot { it.id == id || it.uid == id })
    }

    fun stageUriAttachment(uri: Uri, kind: ChatAttachment.Kind, fallbackName: String): Boolean {
        val isAppComposerUri = uri.authority == "${context.packageName}.fileprovider"
        if (kind == ChatAttachment.Kind.FILE && !isAppComposerUri) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        val metadata = resolveAttachmentMetadata(context, uri, fallbackName)
        val added = addAttachment(
            ChatAttachment(
                kind = kind,
                uri = uri,
                displayName = metadata.displayName,
                mimeType = metadata.mimeType,
                sizeBytes = metadata.sizeBytes
            )
        )
        if (!added) ComposerTextFileStore.discardIfOwned(context, uri)
        if (kind == ChatAttachment.Kind.FILE && added && !isAppComposerUri) {
            recentFileUri = uri.toString()
            recentAttachmentPrefs.edit().putString("uri", recentFileUri).apply()
        }
        return added
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { stageUriAttachment(it, ChatAttachment.Kind.FILE, "file") }
    }
    // Photo Picker grants access only to selected media and falls back to
    // ACTION_OPEN_DOCUMENT on devices where the picker is unavailable.
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri?.let { stageUriAttachment(it, ChatAttachment.Kind.IMAGE, "image") }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri?.let { stageUriAttachment(it, ChatAttachment.Kind.VIDEO, "video") }
    }
    val textPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { stageUriAttachment(it, ChatAttachment.Kind.FILE, "text.txt") }
    }
    var showCameraXCapture by rememberSaveable { mutableStateOf(false) }
    var cameraXCapturePath by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraPermissionRequestInFlight by rememberSaveable { mutableStateOf(false) }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraPermissionRequestInFlight = false
        if (granted) {
            showCameraXCapture = true
        } else {
            cameraXCapturePath?.let { File(it).delete() }
            cameraXCapturePath = null
        }
    }
    var pendingCameraCapturePath by rememberSaveable { mutableStateOf<String?>(null) }
    // Let Android's camera app own capture and camera permissions; AIRI only grants it
    // temporary write access to this FileProvider-scoped destination.
    val cameraCaptureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val captureFile = pendingCameraCapturePath?.let { path -> File(path) }
        pendingCameraCapturePath = null
        if (CameraCaptureSupport.isUsableResult(success, captureFile)) {
            val outputFile = requireNotNull(captureFile)
            val outputUri = runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outputFile)
            }.getOrNull()
            if (outputUri == null) {
                outputFile.delete()
                scope.launch { snackbarHost.showSnackbar(context.getString(R.string.camera_capture_failed)) }
            } else {
                val added = stageUriAttachment(outputUri, ChatAttachment.Kind.CAMERA, outputFile.name)
                if (added) {
                    scope.launch { snackbarHost.showSnackbar(context.getString(R.string.photo_captured)) }
                } else {
                    outputFile.delete()
                }
            }
        } else {
            captureFile?.delete()
            if (success) {
                scope.launch { snackbarHost.showSnackbar(context.getString(R.string.camera_capture_failed)) }
            }
        }
    }
    fun launchSystemCameraFallback() {
        if (pendingCameraCapturePath != null) return
        val outputFile = CameraCaptureSupport.createOutputFile(context.cacheDir)
        if (outputFile == null) {
            scope.launch { snackbarHost.showSnackbar(context.getString(R.string.camera_capture_failed)) }
            return
        }
        val outputUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outputFile)
        }.getOrElse {
            outputFile.delete()
            scope.launch { snackbarHost.showSnackbar(context.getString(R.string.camera_capture_failed)) }
            return
        }
        pendingCameraCapturePath = outputFile.absolutePath
        runCatching { cameraCaptureLauncher.launch(outputUri) }
            .onFailure { error ->
                pendingCameraCapturePath = null
                outputFile.delete()
                val message = if (error is ActivityNotFoundException) {
                    R.string.camera_app_unavailable
                } else {
                    R.string.camera_capture_failed
                }
                scope.launch { snackbarHost.showSnackbar(context.getString(message)) }
            }
    }
    fun launchCameraCapture() {
        val hasCameraFeature = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        if (!hasCameraFeature) {
            launchSystemCameraFallback()
            return
        }
        if (!CameraCaptureSupport.canStartCapture(
                isBusy = pendingCameraCapturePath != null || showCameraXCapture || cameraPermissionRequestInFlight,
                hasCameraFeature = hasCameraFeature,
            )) return
        val outputFile = CameraCaptureSupport.createOutputFile(context.cacheDir)
        if (outputFile == null) {
            scope.launch { snackbarHost.showSnackbar(context.getString(R.string.camera_capture_failed)) }
            return
        }
        cameraXCapturePath = outputFile.absolutePath
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            cameraPermissionRequestInFlight = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        showCameraXCapture = true
    }

    // Converted long prompts arrive from the ViewModel as a URI and must be
    // staged into the active conversation draft before the original field is cleared.
    LaunchedEffect(Unit) {
        viewModel.stagedAttachmentUri.collect { uri ->
            stageUriAttachment(uri, ChatAttachment.Kind.FILE, "prompt.txt")
        }
    }

    val exportMdLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri: Uri? ->
        scope.launch {
            val success = uri != null && ChatExporter.exportToUri(context, uri, messages, "text/markdown")
            snackbarHost.showSnackbar(if (success) context.getString(R.string.export_success) else context.getString(R.string.export_failed))
        }
    }
    val exportPdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        scope.launch {
            val success = uri != null && ChatExporter.exportToUri(context, uri, messages, "application/pdf")
            snackbarHost.showSnackbar(if (success) context.getString(R.string.export_success) else context.getString(R.string.export_failed))
        }
    }
    val plusPickerRequest by viewModel.pendingPlusPickerRequest.collectAsStateWithLifecycle()
    LaunchedEffect(plusPickerRequest) {
        when (plusPickerRequest) {
            ChatViewModel.PlusPickerRequest.IMAGE     -> { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)); viewModel.consumePlusPickerRequest() }
            ChatViewModel.PlusPickerRequest.CAMERA    -> { launchCameraCapture(); viewModel.consumePlusPickerRequest() }
            ChatViewModel.PlusPickerRequest.FILE      -> { filePicker.launch(arrayOf("*/*"));        viewModel.consumePlusPickerRequest() }
            ChatViewModel.PlusPickerRequest.SKILLS    -> { onNavigate(AiriRoute.SKILL_MANAGER);     viewModel.consumePlusPickerRequest() }
            ChatViewModel.PlusPickerRequest.SANDBOX   -> { onNavigate(AiriRoute.SANDBOX_WORKSPACE); viewModel.consumePlusPickerRequest() }
            ChatViewModel.PlusPickerRequest.WORKSPACE -> { onNavigate(AiriRoute.WORKSPACE);         viewModel.consumePlusPickerRequest() }
            ChatViewModel.PlusPickerRequest.TERMINAL  -> { onNavigate(AiriRoute.TERMINAL);          viewModel.consumePlusPickerRequest() }
            null -> { /* no-op */ }
        }
    }
    // When the user taps "Edit" in the user bubble contextual menu, prefillInput()
    // sets pendingPrefill which is observed here and forwarded to AiriChatInputBar
    // via a shared mutableState key (externalInputText).
    val pendingPrefill by viewModel.pendingPrefill.collectAsStateWithLifecycle()
    var externalInputText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingPrefill) {
        val text = pendingPrefill
        if (text != null) {
            externalInputText = text
            viewModel.consumePrefill()
        }
    }

    // History panel state (replaces drawer for RTL history side panel)
    var showHistoryPanel by remember { mutableStateOf(false) }
    var showTaskInfo by remember { mutableStateOf(false) }
    val latestTaskUserMessage = messages.asReversed().firstOrNull { it.isUser }
    val taskExecutionId = agentState.executionId.takeIf { it.isNotBlank() }
        ?: messages.asReversed().firstOrNull { !it.isUser }?.executionTraceId
    val taskMetrics by remember(taskExecutionId, agentActivityState.value) {
        derivedStateOf {
            taskActivityMetrics(agentActivityState.value, taskExecutionId)
        }
    }
    val taskUnderstanding = remember(latestTaskUserMessage?.id, latestTaskUserMessage?.text, latestTaskUserMessage?.taskUnderstanding) {
        latestTaskUserMessage?.taskUnderstanding
            ?: latestTaskUserMessage?.text?.takeIf { it.isNotBlank() }?.let {
                com.airi.assistant.agent.request.StructuredTaskUnderstanding.understand(it)
            }
    }
    val taskInfoSnapshot = remember(taskUnderstanding, agentState) {
        TaskInfoSnapshot(
            goal = taskUnderstanding?.userGoal.orEmpty(),
            taskType = taskUnderstanding?.taskType?.name.orEmpty(),
            requestedOutcome = taskUnderstanding?.requestedOutcome?.name.orEmpty(),
            confidencePercent = ((taskUnderstanding?.confidence ?: 0.0) * 100).toInt().coerceIn(0, 100),
            capabilities = taskUnderstanding?.requiredCapabilities?.map { it.name }?.sorted().orEmpty(),
            constraints = taskUnderstanding?.constraints.orEmpty(),
            missingInformation = taskUnderstanding?.missingInformation.orEmpty(),
            subtasks = taskUnderstanding?.subtasks?.map { it.goal }.orEmpty(),
            currentAction = agentState.activeNodeAction.ifBlank { agentState.currentAction },
            completedSteps = agentState.nodesCompleted.coerceAtLeast(agentState.currentStep),
            totalSteps = agentState.nodesTotal.coerceAtLeast(agentState.totalSteps),
        )
    }
    val hasTaskContext = latestTaskUserMessage != null || agentState.isWorking
    // The assistant turn owns the live trace when it has an execution-scoped
    // event stream. Do not render a second copy above the composer.
    val hasInlineExecutionSurface by remember {
        derivedStateOf {
            agentState.executionId.isNotBlank() && (
                agentState.isWorking || executionTraceState.value.any {
                    it.executionId == agentState.executionId && it.sessionId == currentSessionId
                }
            )
        }
    }

    Scaffold(
        modifier             = Modifier.fillMaxSize(),
        containerColor       = AiriTheme.background,
        // Disable Scaffold's automatic WindowInsets.ime padding — the bottomBar
        // Column owns .imePadding() exclusively, preventing double application
        // that caused the input bar to jump too far up on keyboard open.
        contentWindowInsets  = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHost) },
        topBar = {
            AiriChatTopBar(
                modelState             = modelState,
                agentState             = agentState,
                agentMode              = agentMode,
                showMenu               = showMenu,
                showOverflowActions    = hasUserMessages,
                dailyCreditsRemaining  = dailyCreditsRemaining,
                onHistoryOpen     = { showHistoryPanel = true },
                onExit            = { onNavigate(AiriRoute.HISTORY) },
                onModelPickerOpen = { showModelPicker = true },
                onToggleDropdown  = { showMenu = !showMenu },
                onDismissDropdown = { showMenu = false },
                onGenSettings     = { showMenu = false; showGenSettings = true },
                onModeSelected    = { viewModel.setAgentMode(it) },
                onSwitchModel     = { showMenu = false; onNavigate(AiriRoute.MODELS) },
                onExportChat      = { showMenu = false; exportChatLauncher.launch(ChatExporter.buildFileName("md")) },
                onShareChat       = { showMenu = false; shareChatTranscript(context, messages) },
                currentSessionTitle = currentSession?.title.orEmpty(),
                sessionActions = sessionActions,
                isCurrentSessionPinned = currentSession?.isPinned == true,
                onSetSessionPinned = { isPinned -> viewModel.setCurrentSessionPinned(isPinned) },
                isCurrentSessionFavorite = currentSessionId in favoriteSessionIds,
    onSetSessionFavorite = { favorite -> viewModel.setSessionFavorite(currentSessionId, favorite) },
                onArchiveSession = { viewModel.archiveSession(currentSessionId) },
                onRenameChat      = { title -> viewModel.renameCurrentSession(title) },
                onNewChat         = { viewModel.clearMessages() },
                planLabel          = stringResource(if (isProPlan) R.string.plan_pro_badge else R.string.plan_free_badge),
                isProPlan          = isProPlan,
                onPointsClick     = { onNavigate(if (isProPlan) AiriRoute.PRO_PLAN else AiriRoute.FREE_PLAN) },
                onSearchOpen      = { showChatSearch = true },
                taskMetrics       = taskMetrics,
                hasTaskContext    = hasTaskContext,
                onTaskInfoOpen    = { showTaskInfo = true },
                onNavigate        = onNavigate
            )
        },
            bottomBar = {
                Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                    // Fallback plan dock for executions without an inline trace.
                    // When the assistant turn owns the live trace, showing this
                    // surface too would duplicate the same execution above the
                    // composer.
                    if (isPanelVisible && showPanel && !hasInlineExecutionSurface) {
                        com.airi.assistant.ui.plan.AgentPlanOverlay(
                            modifier = Modifier.fillMaxWidth(),
                            planViewModel = agentPlanViewModel
                        )
                    }
                    // The live execution feed is rendered inside the assistant
                    // turn below; do not render a second bottom-bar feed.
                // A compact AgentStatusChip is shown here for 1–2 step executions.
                // Attachment chips are now rendered inside the input pill (AiriChatInputBar).
                // : stringResource(R.string.chat_compressing_history) chip shown while ConversationSummarizer runs.
                // Non-blocking: chat remains usable. Chip auto-dismisses when done.
                if (isSummarizing) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = AIRIShapes.xl,
                            color = AiriTheme.surfaceVariant,
                            modifier = Modifier
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    color = CosmicAccent,
                                    strokeWidth = 1.5.dp
                                )
                                Text(
                                    stringResource(R.string.chat_compressing_history),
                                    fontSize = 11.sp,
                                    color = AiriTheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Memory acceptance banner
                if (pendingSummary != null) {
                    pendingSummary?.let { summary ->
                        MemoryAcceptanceBanner(
                            summary = summary,
                            onAccept = { viewModel.acceptSummary(currentSessionId, summary) },
                            onReject = { viewModel.rejectSummary() }
                        )
                    }
                }

                AdvancedChatInputBar(
                    modelState    = modelState,
                    isGenerating  = agentState.isWorking,
                    isDispatchingAttachment = attachmentDispatchInFlight,
                    isLongTextConversionInFlight = longTextConversionInFlight,
                    voiceInput    = voiceInput,
                    voicePartial  = partialVoiceInput,
                    smartReplies  = smartReplies,
                    hasUserSentMessage = messages.any { it.isUser },
                    agentTaskLabel = agentState.activeNodeAction.ifBlank { agentState.activeGoalDescription },
                    agentCompletedSteps = agentState.nodesCompleted,
                    agentTotalSteps = agentState.nodesTotal,
                    agentTaskCompleted = agentState.executionStage == ExecutionStage.COMPLETED,
                    onSend        = { text, onAccepted ->
                            val toSend = pendingAttachments
                            if (toSend.isNotEmpty()) {
                                val dispatch: () -> Unit = {
                                if (toSend.any {
                                        com.airi.assistant.ui.viewmodel.AttachmentDispatchPolicy.sensitiveFileWarning(it.safeDisplayName) != null
                                    }) {
                                    scope.launch {
                                        snackbarHost.showSnackbar(context.getString(R.string.attachment_sensitive_warning))
                                    }
                                }
                                viewModel.sendMessageWithAttachments(
                                    input = text,
                                    attachments = toSend,
                                    cloudAttachmentConsent = true,
                                    onAccepted = {
                                        viewModel.clearCurrentComposerDraft()
                                        onAccepted()
                                    },
                                    onRejected = { failure ->
                                        val messageRes = AttachmentDispatchFailurePresentation.messageResource(failure)
                                        scope.launch { snackbarHost.showSnackbar(context.getString(messageRes)) }
                                    },
                                )
                            }
                            if (viewModel.requiresCloudAttachmentConsent()) {
                                cloudAttachmentNames = toSend.joinToString(limit = 5, truncated = "…") { it.safeDisplayName }
                                cloudAttachmentProvider = modelState.activeCloudProvider?.displayName.orEmpty()
                                cloudAttachmentProviderKey = modelState.activeCloudProvider
                                rememberCloudAttachmentConsent = false
                                pendingCloudAttachmentDispatch = dispatch
                            } else {
                                dispatch()
                            }
                        } else if (viewModel.requiresLongTextCloudConsent(text)) {
                            cloudAttachmentNames = context.getString(R.string.attachment_cloud_long_text_label, text.length)
                            cloudAttachmentProvider = modelState.activeCloudProvider?.displayName.orEmpty()
                            cloudAttachmentProviderKey = modelState.activeCloudProvider
                            rememberCloudAttachmentConsent = false
	                            pendingCloudAttachmentDispatch = {
	                                viewModel.sendMessage(
	                                    text,
	                                    cloudAttachmentConsent = true,
	                                    onAccepted = {
	                                        viewModel.clearCurrentComposerDraft()
	                                        onAccepted()
	                                    },
	                                )
	                            }
	                        } else {
	                            viewModel.sendMessage(
	                                text,
	                                onAccepted = {
	                                    viewModel.clearCurrentComposerDraft()
	                                    onAccepted()
	                                },
	                            )
                        }
                    },
                    onCancel      = {
                        // The stop button is a hard user interrupt: stop model,
                        // tool/terminal work, STT, VAD and any active TTS output.
                        if (attachmentDispatchInFlight) {
                            viewModel.cancelAttachmentDispatch()
                        }
                        viewModel.cancelGeneration()
                        voiceManager.stopVadIfRunning()
                        stopInAppStt()
                        voiceManager.stopSpeaking()
                        if (ttsStreamingActive) {
                            voiceManager.ttsStreamFlush()
                            ttsStreamingActive = false
                        }
                        speakNextResponse = false
                        lastTtsStreamLen = 0
                        isVadInterrupting.value = false
                        voiceStateRef.value = VoiceSessionState.IDLE
                        voiceState = VoiceSessionState.IDLE
                        liveChatActiveRef.value = false
                    },
                    onSmartReply  = { reply -> viewModel.clearSmartReplies(); viewModel.sendMessage(reply) },
                    // Edit first: the full request goes into the composer instead of being sent.
                    onSmartReplyEdit    = { reply -> viewModel.clearSmartReplies(); viewModel.prefillInput(reply) },
                    onSmartReplyDismiss = viewModel::clearSmartReplies,
                    onPickImage   = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onPickVideo   = { videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                    onPickText    = { textPicker.launch(arrayOf("text/*", "application/json", "application/xml")) },
                    onPickFile    = { filePicker.launch(arrayOf("*/*")) },
                    onPickRecentFile = {
                        val uri = recentFileUri?.let(Uri::parse)
                        val readable = uri != null && runCatching {
                            context.contentResolver.openInputStream(uri)?.use { }
                            true
                        }.getOrDefault(false)
                        if (uri != null && readable) {
                            stageUriAttachment(uri, ChatAttachment.Kind.FILE, "recent file")
                        } else {
                            recentFileUri = null
                            recentAttachmentPrefs.edit().remove("uri").apply()
                            scope.launch { snackbarHost.showSnackbar(context.getString(R.string.no_recent_files)) }
                        }
                    },
                    onOpenPromptBuilder = { onNavigate(AiriRoute.PROMPT_BUILDER) },
                    onTakePhoto   = { launchCameraCapture() },
                    voiceState        = voiceState,
                    isVadInterrupting = isVadInterrupting.value,
                    onMicClick        = mic@{
                        if (voiceState == VoiceSessionState.SPEAKING) {
                            voiceManager.stopVadIfRunning(); voiceManager.stopSpeaking()
                            isVadInterrupting.value = false; voiceStateRef.value = VoiceSessionState.IDLE
                            voiceState = VoiceSessionState.IDLE; return@mic
                        }
                        if (voiceState == VoiceSessionState.LISTENING) { stopInAppStt(); return@mic }
                        when {
                            !VoskModelManager.isReady(context) -> onNavigate(AiriRoute.VOICE_SETTINGS)
                            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> startInAppStt(autoSend = false)
                            else -> micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onVoiceChatClick  = vc@{
                        if (voiceState == VoiceSessionState.SPEAKING) {
                            voiceManager.stopVadIfRunning(); voiceManager.stopSpeaking()
                            isVadInterrupting.value = false; voiceStateRef.value = VoiceSessionState.IDLE
                            voiceState = VoiceSessionState.IDLE
                            if (liveChatActiveRef.value) liveChatActiveRef.value = false; return@vc
                        }
                        if (voiceState == VoiceSessionState.LISTENING) {
                            if (liveChatActiveRef.value) liveChatActiveRef.value = false
                            stopInAppStt(); return@vc
                        }
                        // The active voice-chat path is local Vosk STT plus Android TTS.
                        // Realtime providers remain isolated until their PCM transport is wired end-to-end;
                        // the UI must never claim a cloud session when it is using local recognition.
                        when {
                            !voiceCapability.speechRecognitionReady -> onNavigate(AiriRoute.VOICE_SETTINGS)
                            !voiceCapability.inferenceReady -> onNavigate(AiriRoute.MODELS)
                            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                                == PackageManager.PERMISSION_GRANTED -> {
                                viewModel.toggleVoiceMode()
                                if (!voiceModeActive) {
                                    liveChatActiveRef.value = true
                                    startInAppStt(autoSend = true)
                                } else {
                                    liveChatActiveRef.value = false
                                    stopInAppStt()
                                }
                            }
                            else -> voiceChatPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onVoiceConsumed      = { voiceInput = ""; voiceState = VoiceSessionState.IDLE },
                    onOpenModels         = { onNavigate(AiriRoute.MODELS) },
                    onNavigate           = onNavigate,
                    // : stage converted file as attachment
                    onStageFile          = { uri -> viewModel.stageAttachmentUri(uri) },
                    draftText            = currentComposerDraft?.text.orEmpty(),
                    onDraftTextChanged   = viewModel::updateComposerText,
                    externalInputText    = externalInputText,
                    onExternalInputConsumed = { externalInputText = null },
                    onUserStartedTyping  = {
                        // A new draft invalidates follow-ups generated for the
                        // previous assistant turn; never show stale actions.
                        viewModel.clearSmartReplies()
                        if (voiceState == VoiceSessionState.SPEAKING) {
                            voiceManager.stopVadIfRunning(); voiceManager.stopSpeaking()
                            isVadInterrupting.value = false; voiceState = VoiceSessionState.IDLE
                        }
                        if (liveChatActiveRef.value) liveChatActiveRef.value = false
                    },
                    isPlanModeActive  = isPlanModeActive,
                    onPlanModeToggle  = { viewModel.togglePlanMode() },
                    onOpenToolPicker  = { onNavigate(AiriRoute.CONNECTORS) },
                    onOpenSkillPicker = { onNavigate(AiriRoute.SKILL_MANAGER) },
                    activeToolCount   = com.airi.assistant.agent.loop.tool.BuiltinTools.ALL.size,
                    activeSkillCount  = activeSkillCount,
                    onWebClick        = { viewModel.prefillInput("/skill:web_search ") },
                    onCodeClick       = { viewModel.prefillInput("/skill:code_assistant ") },
                    skillSuggestions = skillSuggestions,
                    knowledgeSuggestions = knowledgeSuggestions,
                    onSkillQueryChanged = { query ->
                        skillSuggestions = viewModel.searchSkillsForQuery(query)
                        knowledgeSuggestions = emptyList()
                    },
                    onKnowledgeQueryChanged = { query ->
                        skillSuggestions = emptyList()
                        val version = knowledgeSearchVersion + 1
                        knowledgeSearchVersion = version
                        scope.launch {
                            val results = viewModel.searchKnowledgeForQuery(query)
                            if (version == knowledgeSearchVersion) knowledgeSuggestions = results
                        }
                    },
                    // Pass attachments so they render inside the pill
                    attachments         = pendingAttachments,
                    onDropFiles          = { uris ->
                        uris.forEach { uri ->
                            stageUriAttachment(uri, ChatAttachment.Kind.FILE, "dropped_file")
                        }
                    },
                    onRemoveAttachment  = { uid -> removeAttachment(uid) },
                    bottomNavVisible = bottomNavVisible,
                    onBottomNavToggle = onBottomNavToggle,
                    imageInputEnabled = capabilityDescriptor.isReady(com.airi.assistant.execution.Capability.IMAGE_UNDERSTANDING)
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (showChatSearch) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    shape = AIRIShapes.md,
                    color = AiriTheme.surface,
                    border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Search, contentDescription = null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        OutlinedTextField(
                            value = chatSearchQuery,
                            onValueChange = { chatSearchQuery = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.chat_search_hint), fontSize = 13.sp) },
                            label = { Text(stringResource(R.string.chat_search), fontSize = 11.sp) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = CosmicAccent,
                                unfocusedBorderColor = Color.Transparent
                            )
                        )
                        if (chatSearchQuery.isNotBlank()) {
                            Text(
                                text = filteredChatMessages.size.toString(),
                                color = AiriTheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                        IconButton(onClick = { showChatSearch = false; chatSearchQuery = "" }) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.close), tint = AiriTheme.onSurfaceVariant)
                        }
                    }
                }
            }
            ChatMessageList(
                messages      = filteredChatMessages,
                streamingTextFlow = viewModel.streamingText,
                isGenerating  = generationBelongsToCurrentSession,
                currentSessionId = currentSessionId,
                generationStoppedNotice = generationStoppedNotice,
                generationStoppedReplyToMessageId = generationStoppedReplyToMessageId,
                // Keep the entitlement as a stable logical value; each child
                // resolves the visible badge through the active locale.
                isProPlan      = isProPlan,
                executionError = visibleExecutionError,
                inlineTraceExecutionId = agentState.executionId,
                inlineTraceEntries = {
                    executionTraceState.value.filter {
                        it.executionId == agentState.executionId &&
                            it.sessionId == currentSessionId
                    }
                },
                inlineActivityEvents = {
                    agentActivityState.value.filter { it.executionId == agentState.executionId }
                },
                inlineTraceWorking = agentState.isWorking &&
                    agentState.sessionId == currentSessionId,
                inlineApprovalRequest = agentState.confirmationRequest?.takeIf {
                    it.executionId.isBlank() || it.executionId == agentState.executionId
                },
                onApproval = { approved, rememberForRun ->
                    viewModel.confirmAccessibilityAction(approved, rememberForRun)
                },
                finalAnswerVerification = agentState.finalAnswerVerification.takeIf { generationBelongsToCurrentSession || !agentState.isWorking },
                sessionLoadState = sessionLoadState,
                onRetrySession = { id -> id?.let(viewModel::loadSession) },
                onRetryMessage = { text -> viewModel.sendMessage(text) },
                onLoadOlderMessages = viewModel::loadOlderMessages,
                focusRequest = messageFocus,
                onFocusHandled = { request -> viewModel.consumeMessageFocus(request) },
                onOpenModels  = { onNavigate(AiriRoute.MODELS) },
                onShareAiResponse = { response -> shareAiResponse(context, response) },
                onSpeak = { text ->
                    voiceManager.stopVadIfRunning(); voiceManager.stopSpeaking()
                    isVadInterrupting.value = false
                    voiceState = VoiceSessionState.SPEAKING
                    voiceStateRef.value = VoiceSessionState.SPEAKING
                    voiceManager.speak(text)
                },
                onInteractiveAction = { action -> viewModel.handleGenerativeUiAction(action) },
                onLocalInteractiveAction = { action -> viewModel.recordLocalGenerativeUiAction(action) },
                generativeUiStateStore = viewModel.generativeUiStateStore,
                generativeUiEnabled = ExperimentManager.getBool(ExperimentManager.GEN_UI_ROLLOUT),
                profileDisplayName = profileDisplayName,
                onEditMessage      = { text -> viewModel.prefillInput(text) },
                onDeleteMessage    = { message ->
                    scope.launch {
                        viewModel.deleteMessage(message).onFailure {
                            snackbarHost.showSnackbar(context.getString(R.string.message_delete_failed))
                        }
                    }
                },
                onExportPdf        = { exportPdfLauncher.launch(ChatExporter.buildFileName("pdf")) },
                onExportMarkdown   = { exportMdLauncher.launch(ChatExporter.buildFileName("md")) },
                onFeedback         = { uid, liked -> viewModel.submitFeedback(uid, liked) },
                onOpenRun          = { runId -> onNavigate(AiriRoute.agentRun(runId)) },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = if (showChatSearch) 72.dp else 0.dp)
            )
            if (showChatSearch && chatSearchQuery.isNotBlank() && filteredChatMessages.isEmpty()) {
                Surface(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    shape = AIRIShapes.md,
                    color = AiriTheme.surfaceVariant
                ) {
                    Text(
                        stringResource(R.string.chat_search_no_results),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                    )
                }
            }

            // Shown when the user is in live/duplex voice mode
            if (liveChatActiveRef.value || voiceState != VoiceSessionState.IDLE) {
                com.airi.assistant.ui.components.VoiceLiveOverlay(
                    voiceState = voiceState,
                    caption    = if (voiceState == VoiceSessionState.PROCESSING) "…" else "",
                    onStop     = {
                        voiceManager.stopVadIfRunning()
                        voiceManager.stopSpeaking()
                        stopInAppStt()
                        liveChatActiveRef.value = false
                        isVadInterrupting.value = false
                        voiceStateRef.value = VoiceSessionState.IDLE
                        voiceState = VoiceSessionState.IDLE
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                )
            }
            // Release builds suppress diagnostics regardless of stored preferences.
            val isDebugVisible = DebugOverlayPolicy.shouldShowDiagnostics(
                com.airi.assistant.BuildConfig.DEBUG,
                viewModel.isDebugModeEnabled(),
            )
            if (isDebugVisible) {
                Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp)) {
                    com.airi.assistant.ui.debug.DebugOverlay()
                }
            }
            // : Offline mode banner — shown when device has no internet.
            // Informs the user that cloud models are unavailable and local model is active.
            if (!isOnline) {
                Box(modifier = Modifier.align(Alignment.TopCenter)) {
                Surface(
                    color    = Color(0xFF1A1A2E),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier              = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment     = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector        = androidx.compose.material.icons.Icons.Outlined.WifiOff,
                            contentDescription = null,
                            tint               = AiriTheme.onSurfaceVariant,
                            modifier           = Modifier.size(16.dp)
                        )
                        Text(
                            text     = stringResource(R.string.chat_offline_local_only),
                            color    = AiriTheme.onBackground.copy(alpha = 0.75f),
                            fontSize = 12.sp
                        )
                    }
                }
            }
            }

            // Context Reset Warning Banner — only shown in debug/developer mode.
            // In production builds this is an implementation detail logged to audit log only.
            val showContextResetBanner = DebugOverlayPolicy.shouldShowDiagnostics(
                com.airi.assistant.BuildConfig.DEBUG,
                viewModel.isDebugModeEnabled(),
            ) &&
                contextResetWarning != null
            val topOffset = if (!isOnline) 48.dp else 0.dp
            if (showContextResetBanner) {
                Box(modifier = Modifier.align(Alignment.TopCenter).padding(top = topOffset)) {
                Surface(
                    color    = Color(0xFFB45309),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier              = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment     = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment     = Alignment.CenterVertically,
                            modifier              = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector        = androidx.compose.material.icons.Icons.Outlined.Warning,
                                contentDescription = null,
                                tint               = Color.White,
                                modifier           = Modifier.size(16.dp)
                            )
                            Text(
                                text     = stringResource(R.string.chat_context_reset_conversation),
                                color    = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        TextButton(onClick = { viewModel.acknowledgeContextReset() }) {
                            Text(stringResource(R.string.ok), color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
    }

    // History panel — slides from start side
    if (showHistoryPanel) {
        AiriHistoryPanel(
            viewModel = viewModel,
            onDismiss = { showHistoryPanel = false },
            onSessionSelected = {
                showHistoryPanel = false
                onNavigate(AiriRoute.CHAT)
            },
            onNewChat = {
                viewModel.clearMessages()
                showHistoryPanel = false
            }
        )
    }

	if (showTaskInfo) {
	    TaskInfoBottomSheet(
	        isWorking = agentState.isWorking,
	        executionId = agentState.executionId.takeIf { it.isNotBlank() } ?: latestCompletedExecutionId,
	        taskInfo = taskInfoSnapshot,
	        onDismiss = { showTaskInfo = false }
	    )
	}

    // Model picker bottom sheet
    if (showModelPicker) {
        AiriModelPickerSheet(
            modelState = modelState,
            viewModel  = viewModel,
            snackbarHost = snackbarHost,
            onDismiss  = { showModelPicker = false },
            onNavigateToModels = { showModelPicker = false; onNavigate(AiriRoute.MODELS) }
        )
    }

    if (showGenSettings) {
        GenerationSettingsDialog(viewModel = viewModel, onDismiss = { showGenSettings = false })
    }
    pendingCloudAttachmentDispatch?.let { dispatch ->
        val rememberConsentDescription = stringResource(R.string.attachment_cloud_consent_remember)
        AlertDialog(
            onDismissRequest = {
                pendingCloudAttachmentDispatch = null
                cloudAttachmentNames = ""
                cloudAttachmentProvider = ""
                cloudAttachmentProviderKey = null
                rememberCloudAttachmentConsent = false
            },
            containerColor = AiriTheme.surface,
            shape = AIRIShapes.xl,
            icon = {
                Icon(
                    Icons.Outlined.CloudUpload,
                    contentDescription = null,
                    tint = CosmicAccent,
                )
            },
            title = {
                Text(
                    stringResource(R.string.attachment_cloud_consent_title),
                    color = AiriTheme.onBackground,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        stringResource(R.string.attachment_cloud_consent_message, cloudAttachmentProvider, cloudAttachmentNames),
                        color = AiriTheme.onBackground.copy(alpha = 0.8f),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = rememberCloudAttachmentConsent,
                            onCheckedChange = { rememberCloudAttachmentConsent = it },
                            modifier = Modifier.semantics {
                                contentDescription = rememberConsentDescription
                            },
                        )
                        Text(
                            text = stringResource(R.string.attachment_cloud_consent_remember),
                            color = AiriTheme.onBackground,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (rememberCloudAttachmentConsent) {
                        viewModel.setCloudAttachmentConsentAllowed(cloudAttachmentProviderKey, true)
                    }
                    pendingCloudAttachmentDispatch = null
                    cloudAttachmentNames = ""
                    cloudAttachmentProvider = ""
                    cloudAttachmentProviderKey = null
                    rememberCloudAttachmentConsent = false
                    dispatch()
                }) { Text(stringResource(R.string.attachment_cloud_consent_send_once)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingCloudAttachmentDispatch = null
                    cloudAttachmentNames = ""
                    cloudAttachmentProvider = ""
                    cloudAttachmentProviderKey = null
                    rememberCloudAttachmentConsent = false
                }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    modelState.loadError?.let { error ->
        ModelErrorDialog(
            error = error,
            errorType = modelState.loadErrorType.name,
            onDismiss = { viewModel.clearModelError() }
        )
    }
    if (showCameraXCapture) {
        cameraXCapturePath?.let { path ->
            CameraXCaptureDialog(
                outputFile = File(path),
                onUsePhoto = { uri ->
                    showCameraXCapture = false
                    cameraXCapturePath = null
                    if (stageUriAttachment(uri, ChatAttachment.Kind.CAMERA, File(path).name)) {
                        scope.launch { snackbarHost.showSnackbar(context.getString(R.string.photo_captured)) }
                    } else {
                        File(path).delete()
                    }
                },
                onDismiss = {
                    showCameraXCapture = false
                    cameraXCapturePath?.let { File(it).delete() }
                    cameraXCapturePath = null
                },
            )
        }
    }

}
// Chat top bar — credits badge | model pill | history | overflow
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemoryAcceptanceBanner(
    summary: String,
    onAccept: () -> Unit,
    onReject: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp),
        shape = AIRIShapes.md,
        color = CosmicAccent.copy(alpha = 0.1f),
        border = BorderStroke(1.dp, CosmicAccent.copy(alpha = 0.2f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Outlined.Psychology,
                    contentDescription = null,
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = stringResource(R.string.memory_new_knowledge),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = AiriTheme.onBackground
                )
            }

            Text(
                text = summary,
                fontSize = 13.sp,
                color = AiriTheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onReject) {
                    Text(stringResource(R.string.memory_reject), color = AiriTheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onAccept,
                    colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent),
                    shape = AIRIShapes.sm,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)
                ) {
                    Text(stringResource(R.string.memory_accept), color = Color.White)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiriChatTopBar(
    modelState: ModelUiState,
    agentState: AgentState,
    agentMode: AgentMode,
    showMenu: Boolean,
    showOverflowActions: Boolean = true,
    dailyCreditsRemaining: Int = 200,
    planLabel: String = "Free",
    isProPlan: Boolean = false,
    onHistoryOpen: () -> Unit,
    onExit: () -> Unit,
    onModelPickerOpen: () -> Unit,
    onToggleDropdown: () -> Unit,
    onDismissDropdown: () -> Unit,
    onGenSettings: () -> Unit,
    onModeSelected: (AgentMode) -> Unit,
    onSwitchModel: () -> Unit,
    onExportChat: () -> Unit,
    onShareChat: () -> Unit,
    currentSessionTitle: String,
    sessionActions: ChatSessionActionAvailability,
    isCurrentSessionPinned: Boolean,
    onSetSessionPinned: (Boolean) -> Unit,
    isCurrentSessionFavorite: Boolean,
    onSetSessionFavorite: (Boolean) -> Unit,
    onArchiveSession: () -> Unit,
    onRenameChat: (String) -> Unit,
    onNewChat: () -> Unit,
    onPointsClick: () -> Unit = {},
    onSearchOpen: () -> Unit = {},
    taskMetrics: com.airi.assistant.ui.activity.TaskActivityMetrics = com.airi.assistant.ui.activity.TaskActivityMetrics(),
    hasTaskContext: Boolean = taskMetrics.isEligible,
    onTaskInfoOpen: () -> Unit = {},
    onNavigate: (String) -> Unit = {}
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = AiriTheme.background.copy(alpha = 0.92f)
        ),
        navigationIcon = {
            Box(
                modifier = Modifier
                    .padding(start = 12.dp)
                    .clip(AIRIShapes.pill)
                    .background(if (isProPlan) SemanticSuccess.copy(alpha = 0.12f) else AiriTheme.surfaceVariant)
                    .border(0.5.dp, if (isProPlan) SemanticSuccess.copy(alpha = 0.40f) else AiriTheme.outline, AIRIShapes.pill)
                    .clickable { onPointsClick() }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Icon(Icons.Outlined.Bolt, contentDescription = null,
                        tint = AiriTheme.onSurfaceVariant,
                        modifier = Modifier.size(11.dp))
                    Text(planLabel,
                        color = if (isProPlan) SemanticSuccess else AiriTheme.onSurface,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
                }
            }
        },
        title = {
            // Center model selector pill
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .clip(AIRIShapes.pill)
                        .background(ModelPillBg)
                        .border(0.5.dp, ModelPillBorder, AIRIShapes.pill)
                        .clickable { onModelPickerOpen() }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    // Local/Cloud indicator dot
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    agentState.isWorking     -> CosmicAccent
                                    modelState.isModelReady  -> SemanticSuccess
                                    modelState.isCloudReady  -> Color(0xFF4FC3F7)
                                    modelState.isModelLoading -> SemanticWarn
                                    else                     -> AiriTheme.outline
                                }
                            )
                    )
                    Text(
                        text = when {
                            modelState.isModelLoading -> stringResource(R.string.loading_model)
                            modelState.isModelReady || modelState.isCloudReady ->
                                ChatPresentationPolicy.humanModelLabel(
                                    rawId = if (modelState.isModelReady) modelState.selectedModelId else modelState.cloudModelName,
                                    isLocal = modelState.isModelReady,
                                    isCloud = modelState.isCloudReady,
                                )
                            else -> stringResource(R.string.no_model_active)
                        },
                        color = AiriTheme.onBackground.copy(alpha = 0.92f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = AiriTheme.onBackground.copy(alpha = 0.50f),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        },
        actions = {
            var showRenameDialog by remember { mutableStateOf(false) }
            var renameDraft by remember(currentSessionTitle) { mutableStateOf(currentSessionTitle) }
            if (showRenameDialog) {
                AlertDialog(
                    onDismissRequest = { showRenameDialog = false },
                    title = { Text(stringResource(R.string.rename_chat_title)) },
                    text = {
                        OutlinedTextField(
                            value = renameDraft,
                            onValueChange = { renameDraft = it.take(80) },
                            label = { Text(stringResource(R.string.rename_chat_hint)) },
                            singleLine = true
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                onRenameChat(renameDraft)
                                showRenameDialog = false
                            },
                            enabled = renameDraft.trim().isNotBlank()
                        ) { Text(stringResource(R.string.save)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showRenameDialog = false }) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                )
            }
            TaskInfoMenu(
                metrics = taskMetrics,
                hasTaskContext = hasTaskContext,
                onSearch = onSearchOpen,
                onTaskInfo = onTaskInfoOpen,
            )
            // History / clock
            IconButton(onClick = onHistoryOpen) {
                Icon(
                    Icons.Outlined.History,
                    contentDescription = stringResource(R.string.cd_history),
                    tint = AiriTheme.onBackground.copy(alpha = 0.65f),
                    modifier = Modifier.size(20.dp)
                )
            }
            // Overflow menu
            Box {
                if (showMenu && showOverflowActions) {
                    DropdownMenu(
                        expanded  = true,
                        onDismissRequest = onDismissDropdown,
                        modifier = Modifier.background(AiriTheme.surfaceVariant)
                    ) {
                        DropdownMenuItem(
                            text  = { Text(stringResource(R.string.switch_model), color = AiriTheme.onBackground) },
                            leadingIcon = { Icon(Icons.Outlined.Memory, contentDescription = null, tint = AiriTheme.onSurfaceVariant) },
                            onClick = onSwitchModel
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.project_home_add_file), color = AiriTheme.onBackground) },
                            leadingIcon = { Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, tint = AiriTheme.onSurfaceVariant) },
                            onClick = { onDismissDropdown(); onNavigate(AiriRoute.WORKSPACE) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.library_project_files), color = AiriTheme.onBackground) },
                            leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null, tint = AiriTheme.onSurfaceVariant) },
                            onClick = { onDismissDropdown(); onNavigate(AiriRoute.WORKSPACE) }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.attach_recent_tasks), color = AiriTheme.onBackground) },
                            leadingIcon = { Icon(Icons.Outlined.Schedule, contentDescription = null, tint = AiriTheme.onSurfaceVariant) },
                            onClick = { onDismissDropdown(); onNavigate(AiriRoute.AGENT_TASKS) }
                        )
                        if (sessionActions.canShareOrExport || sessionActions.canPinOrRename) {
                            Divider(color = AiriTheme.outline.copy(alpha = 0.35f))
                        }
                        if (sessionActions.canShareOrExport) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.share_chat), color = AiriTheme.onBackground) },
                                leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null, tint = AiriTheme.onSurfaceVariant) },
                                onClick = onShareChat,
                            )
                        }
                        if (sessionActions.canPinOrRename) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(if (isCurrentSessionPinned) R.string.unpin_chat else R.string.pin_chat),
                                        color = AiriTheme.onBackground,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.PushPin,
                                        contentDescription = null,
                                        tint = AiriTheme.onSurfaceVariant,
                                    )
                                },
                                onClick = {
                                    onSetSessionPinned(!isCurrentSessionPinned)
                                    onDismissDropdown()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.rename_chat), color = AiriTheme.onBackground) },
                                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null, tint = AiriTheme.onSurfaceVariant) },
                                onClick = {
                                    renameDraft = currentSessionTitle
                                    showRenameDialog = true
                                    onDismissDropdown()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (isCurrentSessionFavorite) stringResource(R.string.library_remove_favorite) else stringResource(R.string.library_toggle_favorite), color = AiriTheme.onBackground) },
                                leadingIcon = { Icon(if (isCurrentSessionFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder, contentDescription = null, tint = AiriTheme.onSurfaceVariant) },
                                onClick = { onSetSessionFavorite(!isCurrentSessionFavorite); onDismissDropdown() }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.archive_chat), color = AiriTheme.onBackground) },
                                leadingIcon = { Icon(Icons.Outlined.Archive, contentDescription = null, tint = AiriTheme.onSurfaceVariant) },
                                onClick = { onDismissDropdown(); onArchiveSession() }
                            )
                        }
                        if (sessionActions.canShareOrExport) {
                            DropdownMenuItem(
                                text  = { Text(stringResource(R.string.export_chat), color = AiriTheme.onBackground) },
                                leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null, tint = AiriTheme.onSurfaceVariant) },
                                onClick = onExportChat,
                            )
                        }
                    }
                }
                if (showOverflowActions) {
                    IconButton(onClick = onToggleDropdown) {
                        Icon(
                            Icons.Outlined.MoreVert,
                            contentDescription = stringResource(R.string.more_options),
                            tint = AiriTheme.onBackground.copy(alpha = 0.65f)
                        )
                    }
                }
            }
        }
    )
}
// Model picker bottom sheet
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiriModelPickerSheet(
    modelState: ModelUiState,
    viewModel: ChatViewModel,
    snackbarHost: SnackbarHostState,
    onDismiss: () -> Unit,
    onNavigateToModels: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope      = rememberCoroutineScope()
    val context    = LocalContext.current

    // Build a real model list: local models + cloud models from EmbeddedProviderConfig
    val localModels  = modelState.availableModels
    val builtinCloud = remember { com.airi.assistant.execution.cloud.EmbeddedProviderConfig.catalog }
    val activeProv   = remember { mutableStateOf(
        com.airi.assistant.execution.cloud.EmbeddedProviderConfig.getActiveProvider(context)
    ) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AiriTheme.surface,
        dragHandle = {
            Box(modifier = Modifier.padding(vertical = 10.dp)) {
                Box(
                    modifier = Modifier
                        .width(36.dp).height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.25f))
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text(
                text = stringResource(R.string.chat_select_model_title),
                color = AiriTheme.onBackground, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
            )
            if (localModels.isNotEmpty()) {
                Text(
                    stringResource(R.string.chat_on_device_label),
                    color = AiriTheme.onBackground.copy(0.45f), fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    textAlign = TextAlign.End
                )
                localModels.forEach { model ->
                    val isSelected = modelState.isModelReady &&
                        modelState.selectedModelId == model.id
                    ModelPickerRow(
                        name      = model.name,
                        subtitle  = stringResource(R.string.chat_local_privacy),
                        icon      = Icons.Outlined.Memory,
                        isSelected = isSelected,
                        onClick   = {
                            scope.launch {
                                viewModel.selectModel(model.id)
                                onDismiss()
                            }
                        }
                    )
                    Divider(color = AiriTheme.outline.copy(alpha = 0.3f))
                }
                Spacer(Modifier.height(12.dp))
            }
            Text(
                stringResource(R.string.chat_cloud_label),
                color = AiriTheme.onBackground.copy(0.45f), fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                textAlign = TextAlign.End
            )
            builtinCloud.forEach { prov ->
                val isSelected = modelState.isCloudReady &&
                    activeProv.value?.id == prov.id
                ModelPickerRow(
                    name      = prov.displayLabel,
                    subtitle  = prov.description,
                    icon      = Icons.Outlined.Cloud,
                    isSelected = isSelected,
                    onClick   = {
                        scope.launch {
                            if (viewModel.activateBuiltinProvider(prov)) {
                                activeProv.value = prov
                            } else {
                                if (prov.tier == com.airi.assistant.execution.cloud.EmbeddedProviderConfig.ProviderTier.LOCAL_SERVER) {
                                    snackbarHost.showSnackbar(context.getString(R.string.local_endpoint_config_required))
                                } else {
                                    onNavigateToModels()
                                }
                            }
                            onDismiss()
                        }
                    }
                )
                Divider(color = AiriTheme.outline.copy(alpha = 0.3f))
            }

            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onNavigateToModels, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.chat_more_models), color = CosmicAccent, fontSize = 14.sp)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ModelPickerRow(
    name: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isSelected) {
            Box(
                modifier = Modifier.size(22.dp).clip(CircleShape).background(CosmicAccent),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Check, null, tint = AiriTheme.onBackground, modifier = Modifier.size(14.dp))
            }
        } else {
            Spacer(Modifier.size(22.dp))
        }
        Column(
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(name, color = AiriTheme.onBackground, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = AiriTheme.onBackground.copy(0.45f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            modifier = Modifier.size(36.dp).clip(AIRIShapes.sm)
                .background(CosmicAccent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}
// History panel — slides from start edge, shows session list
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiriHistoryPanel(
    viewModel: ChatViewModel,
    onDismiss: () -> Unit,
    onSessionSelected: () -> Unit,
    onNewChat: () -> Unit
) {
    val context = LocalContext.current
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val favoriteSessionIds by viewModel.favoriteSessionIds.collectAsStateWithLifecycle()
    var renameTarget by remember { mutableStateOf<com.airi.assistant.memory.dao.ChatSessionSummary?>(null) }
    var renameDraft by remember { mutableStateOf("") }

    ModalDrawerSheet(
        drawerContainerColor = AiriTheme.surface,
        drawerContentColor   = AiriTheme.onSurface,
        modifier = Modifier.fillMaxWidth(0.88f)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.history_title),
                    color = AiriTheme.onBackground,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable { onDismiss() }
                        .background(AiriTheme.onBackground.copy(alpha = 0.06f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Close,
                        contentDescription = stringResource(R.string.cd_close),
                        tint = AiriTheme.onBackground.copy(alpha = 0.7f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Divider(color = AiriTheme.outline)

            // New conversation button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .clip(AIRIShapes.md)
                    .background(CosmicAccent.copy(alpha = 0.12f))
                    .border(1.dp, CosmicAccent.copy(alpha = 0.30f), AIRIShapes.md)
                    .clickable { onNewChat() }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(AIRIShapes.xs)
                        .background(CosmicAccent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = AiriTheme.onBackground, modifier = Modifier.size(16.dp))
                }
                Text(
                    stringResource(R.string.new_conversation),
                    color = CosmicAccent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (sessions.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Outlined.Forum,
                            contentDescription = null,
                            tint = AiriTheme.onBackground.copy(alpha = 0.25f),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            stringResource(R.string.history_no_sessions),
                            color = AiriTheme.outline,
                            fontSize = 14.sp
                        )
                    }
                }
            } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(sessions, key = { it.id }) { session ->
                            HistorySessionItem(
                                session = session,
                                onSelect = {
                                    viewModel.loadSession(session.id)
                                    onSessionSelected()
                                },
                                onDelete = { viewModel.deleteSession(session.id) },
                                onRename = { renameDraft = session.title; renameTarget = session },
                                onPin = { viewModel.setSessionPinned(session.id, !session.isPinned) },
                                isFavorite = session.id in favoriteSessionIds,
                                onFavorite = { viewModel.setSessionFavorite(session.id, session.id !in favoriteSessionIds) },
                                onArchive = { viewModel.archiveSession(session.id) },
                                icon = historySessionIcon(viewModel.sessionIconKey(session)),
                                onShare = { shareSession(context, session, context.getString(R.string.history_share)) }
                            )
                    }
                }
            }
        }
    }
    renameTarget?.let { session ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = AiriTheme.surface,
            title = { Text(stringResource(R.string.rename_chat), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it.take(80) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.rename_chat_hint)) },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameSession(session.id, renameDraft)
                    renameTarget = null
                }) { Text(stringResource(R.string.rename_chat)) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}
// Message list
@Composable
fun ChatMessageList(
    messages: List<ChatMessage>,
    streamingTextFlow: StateFlow<String>,
    isGenerating: Boolean,
    currentSessionId: String = "",
    generationStoppedNotice: Boolean = false,
    generationStoppedReplyToMessageId: Long? = null,
    isProPlan: Boolean = false,
    executionError: ExecutionErrorProjection? = null,
    inlineTraceExecutionId: String = "",
    inlineTraceEntries: () -> List<ExecutionTraceEvent> = { emptyList() },
    inlineActivityEvents: () -> List<com.airi.assistant.ui.activity.ActivityEvent> = { emptyList() },
    inlineTraceWorking: Boolean = false,
    inlineApprovalRequest: AgentState.ConfirmationRequest? = null,
    onApproval: (approved: Boolean, rememberForRun: Boolean) -> Unit = { _, _ -> },
    sessionLoadState: com.airi.assistant.ui.viewmodel.SessionLoadState = com.airi.assistant.ui.viewmodel.SessionLoadState.NotStarted,
    onRetrySession: (String?) -> Unit = {},
    onRetryMessage: (String) -> Unit = {},
    onLoadOlderMessages: () -> Unit = {},
    focusRequest: com.airi.assistant.ui.viewmodel.MessageFocusRequest? = null,
    onFocusHandled: (com.airi.assistant.ui.viewmodel.MessageFocusRequest) -> Unit = {},
    finalAnswerVerification: FinalAnswerUiState? = null,
    onOpenModels: () -> Unit = {},
    onShareAiResponse: (String) -> Unit = {},
    onSpeak: (String) -> Unit = {},
    onInteractiveAction: (com.airi.assistant.ui.generative.GenerativeUiAction) -> Unit = {},
    onLocalInteractiveAction: (com.airi.assistant.ui.generative.GenerativeUiAction) -> Unit = {},
    generativeUiStateStore: com.airi.assistant.ui.generative.GenerativeUiStateStore? = null,
    generativeUiEnabled: Boolean = true,
    profileDisplayName: String = "",
    onEditMessage: (String) -> Unit = {},
    onDeleteMessage: (ChatMessage) -> Unit = {},
    onExportPdf: (String) -> Unit = {},
    onExportMarkdown: (String) -> Unit = {},
    onFeedback: (uid: String, liked: Boolean) -> Unit = { _, _ -> },
    onOpenRun: ((String) -> Unit)? = null,
    onNavigate: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val scope     = rememberCoroutineScope()
    val streamingText by streamingTextFlow.collectAsStateWithLifecycle()
    val reversedMessages = remember(messages) { messages.reversed() }
    val messageKeys = remember(reversedMessages) { ChatUiPolicy.messageKeys(reversedMessages) }
    // P0 (audit 5.3): project the evidence list once per `messages` change, and cache the
    // per-assistant-message context lazily so each visible row costs O(1) on recomposition
    // instead of rebuilding and re-analysing the whole conversation.
    val turnEvidence = remember(messages) { messages.map { it.toResponseTurnEvidence() } }
    val conversationContext = remember(turnEvidence) {
        CurrentTurnContextResolver.resolve(turnEvidence)
    }
    val perMessageContexts = remember(turnEvidence) {
        HashMap<Long, AssistantConversationContext>()
    }
    val isPinnedToBottom by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 48
        }
    }
    var lastScrolledStreamLen by remember { mutableStateOf(0) }

    // "Open message" from the agent log: wait for the session to load, scroll to the message, and
    // forget the request. Leading items mirror the conditional items declared before the messages.
    LaunchedEffect(focusRequest, reversedMessages, sessionLoadState) {
        val request = focusRequest ?: return@LaunchedEffect
        val leadingItems = listOf(
            generationStoppedNotice,
            executionError != null,
            streamingText.isNotEmpty() && isGenerating,
            isGenerating && streamingText.isEmpty(),
            finalAnswerVerification != null && !isGenerating,
        ).count { it }
        when (val decision = com.airi.assistant.ui.viewmodel.MessageFocusPolicy.decide(
            request, reversedMessages.map { it.id }, leadingItems, sessionLoadState
        )) {
            is com.airi.assistant.ui.viewmodel.MessageFocusDecision.ScrollTo -> {
                listState.scrollToItem(decision.index)
                onFocusHandled(request)
            }
            com.airi.assistant.ui.viewmodel.MessageFocusDecision.Drop -> onFocusHandled(request)
            com.airi.assistant.ui.viewmodel.MessageFocusDecision.Wait -> Unit
        }
    }

    // During a send, the isGenerating effect below owns the initial scroll. Running
    // another scroll for the same message insertion causes a second measure pass and
    // makes the post-send jump look like a freeze. Keep this effect for history/session
    // changes only.
    LaunchedEffect(messages.size) {
        if (!isGenerating && isPinnedToBottom && (messages.isNotEmpty() || streamingText.isNotEmpty())) {
            listState.scrollToItem(0)
        }
        lastScrolledStreamLen = 0
    }

    LaunchedEffect(listState, messages.size, sessionLoadState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { lastVisibleIndex ->
                val ready = sessionLoadState as? com.airi.assistant.ui.viewmodel.SessionLoadState.Ready
                    ?: return@collect
                val totalItems = listState.layoutInfo.totalItemsCount
                if (ready.hasOlder && !ready.isLoadingOlder && totalItems > 0 &&
                    lastVisibleIndex >= totalItems - 6
                ) {
                    onLoadOlderMessages()
                }
            }
    }

    // A newly submitted message owns the reading position: show the response
    // immediately even if the user was browsing older messages above.
    LaunchedEffect(isGenerating) {
        if (isGenerating) {
            lastScrolledStreamLen = 0
            listState.scrollToItem(0)
        }
    }

    // Follow a growing streamed answer only while the user remains at the
    // conversation end. Once a manual gesture moves away, isPinnedToBottom
    // becomes false and the user's reading position is preserved. Returning
    // to the end re-enables follow mode naturally.
    // Audit 5.6: one collector for the whole generation instead of a new effect per token. With
    // reverseLayout the list stays glued to the bottom while offset 0 is kept, so a forced
    // scrollToItem(0) (which triggers another measure pass) is only needed when the list has
    // actually drifted away from it.
    LaunchedEffect(isGenerating) {
        if (!isGenerating) return@LaunchedEffect
        snapshotFlow { streamingText.length }.collect { len ->
            if (len == 0) {
                lastScrolledStreamLen = 0
                return@collect
            }
            if (!isPinnedToBottom) return@collect
            if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
                lastScrolledStreamLen = len
                return@collect
            }
            val grew = len - lastScrolledStreamLen
            if (grew >= 24 || (grew in 1..23 && len < 60)) {
                lastScrolledStreamLen = len
                listState.scrollToItem(0)
            }
        }
    }

    if (messages.isEmpty() && streamingText.isEmpty() && !isGenerating && executionError == null && inlineApprovalRequest == null && sessionLoadState is com.airi.assistant.ui.viewmodel.SessionLoadState.Loading) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = CosmicAccent)
        }
    } else if (messages.isEmpty() && streamingText.isEmpty() && !isGenerating && executionError == null && inlineApprovalRequest == null && sessionLoadState is com.airi.assistant.ui.viewmodel.SessionLoadState.Failed) {
        val failure = sessionLoadState as com.airi.assistant.ui.viewmodel.SessionLoadState.Failed
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 28.dp)
            ) {
                Text(
                    text = stringResource(R.string.chat_session_load_failed),
                    color = AiriTheme.onBackground,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = failure.reason,
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = { onRetrySession(failure.sessionId) }) {
                    Text(stringResource(R.string.chat_retry))
                }
            }
        }
    } else if (messages.isEmpty() && streamingText.isEmpty() && !isGenerating && executionError == null && inlineApprovalRequest == null && !generationStoppedNotice) {
        // Premium empty state — cosmic orb + greeting + suggestion chips
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                val orbAlpha = 0.22f
                Spacer(Modifier.height(28.dp))
                Image(
                    painter = painterResource(R.mipmap.ic_launcher_foreground),
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier
                        .size(28.dp)
                        .graphicsLayer { alpha = orbAlpha }
                )
                Spacer(Modifier.height(12.dp))
                val greetings = listOf(
                    stringResource(R.string.chat_greeting_one),
                    stringResource(R.string.chat_greeting_two),
                    stringResource(R.string.chat_greeting_three)
                )
                // Keep the greeting tied to the current resources so an in-place
                // language change never leaves stale Arabic/English text behind.
                val greeting = greetings.first()
                Text(
                    text = greeting,
                    color = AiriTheme.onBackground.copy(alpha = 0.92f),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 22.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 30.sp
                )
                Spacer(Modifier.height(22.dp))
                val greetingName = profileDisplayName.trim().take(48)
                Text(
                    text = if (greetingName.isBlank()) {
                        stringResource(R.string.chat_how_can_help)
                    } else {
                        stringResource(R.string.chat_how_can_help_name, greetingName)
                    },
                    color = AiriTheme.onBackground.copy(alpha = 0.92f),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 22.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 30.sp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.chat_empty_state_tagline),
                    color = AiriTheme.onSurfaceVariant.copy(alpha = 0.60f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(28.dp))
            }
        }
    } else {
        Box(modifier = modifier) {
            LazyColumn(
                state               = listState,
                modifier            = Modifier
                    .fillMaxSize()
                    .verticalScrollbar(listState),
                reverseLayout       = true,
                contentPadding      = PaddingValues(horizontal = 12.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                inlineApprovalRequest?.let { request ->
                    item(key = "inline-approval-${request.executionId}-${request.requestedAtMs}", contentType = "inline-approval") {
                        InlineApprovalCard(
                            request = request,
                            onApproval = onApproval,
                        )
                    }
                }
                if (streamingText.isNotEmpty() && isGenerating) {
                    item(key = "streaming", contentType = "streaming") {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            AiResponseTurn(
                                traceExecutionId = inlineTraceExecutionId,
                                traceEntries = inlineTraceEntries(),
                                activityEvents = inlineActivityEvents(),
                                traceWorking = inlineTraceWorking,
                                content = {
                                    AiStreamingBubble(
                                        text = streamingText,
                                        messageId = "streaming-${messages.lastOrNull { it.isUser }?.uid ?: "active"}",
                                        conversationContext = conversationContext,
                                        onShare = onShareAiResponse,
                                    )
                                },
                            )
                        }
                    }
                }
                if (isGenerating && streamingText.isEmpty()) {
                    item(key = "thinking", contentType = "thinking") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            if (inlineTraceWorking && inlineTraceExecutionId.isNotBlank()) {
                                InlineExecutionTrace(
                                    executionId = inlineTraceExecutionId,
                                    entries = inlineTraceEntries(),
                                    isWorking = true,
                                    activityEvents = inlineActivityEvents(),
                                )
                            }
                            AiriThinkingRow(label = stringResource(R.string.chat_airi_thinking))
                        }
                    }
                }
                if (finalAnswerVerification != null && !isGenerating) {
                    item(key = "final_answer_verification", contentType = "verification") {
                        FinalAnswerVerificationBadge(finalAnswerVerification)
                    }
                }
                itemsIndexed(reversedMessages, key = { index, _ -> messageKeys[index] }, contentType = { _, msg -> if (msg.isUser) "user" else "assistant" }) { index, msg ->
                    val prevMsg = reversedMessages.getOrNull(index + 1)
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        val hideAvatar = !msg.isUser && prevMsg != null && !prevMsg.isUser
                        if (msg.isUser) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                UserBubble(
                                    text               = msg.text,
                                    imageUri           = msg.imageUri,
                                    attachments        = msg.attachments,
                                    attachmentManifestItems = msg.attachmentManifestItems,
                                    voiceRecordingPath = msg.voiceRecordingPath,
                                    voiceDurationMs    = msg.voiceDurationMs,
                                    onEdit             = { onEditMessage(msg.text) },
                                    onDelete           = { onDeleteMessage(msg) }
                                )
                                if (generationStoppedNotice && generationStoppedReplyToMessageId == msg.id) {
                                    GenerationStoppedBubble()
                                }
                                val failure = executionError?.takeIf {
                                    it.belongsToMessage(
                                        messageId = msg.id,
                                        latestUserMessageId = messages.lastOrNull { message -> message.isUser }?.id,
                                    )
                                }
                                if (failure != null) ExecutionErrorBubble(
                                    error = failure,
                                    onRetry = { onRetryMessage(msg.text) },
                                )
                            }
                        } else {
                            val artifactResolution = remember(msg.text, currentSessionId) {
                                // Audit 5.8: most messages carry no artifact link; skip touching the
                                // lazily-built ArtifactManager (and ServiceLocator) on the UI thread for them.
                                if (!msg.text.contains("airi://artifact/")) {
                                    emptyList()
                                } else {
                                    ArtifactReferenceResolver.resolveDetailed(
                                        text = msg.text,
                                        projectId = currentSessionId,
                                        artifactManager = ServiceLocator.artifactManager,
                                    )
                                }
                            }
                            val artifactReferences = artifactResolution.mapNotNull { it.artifact.takeIf { artifact -> it.isUsable && artifact != null } }
                            val unresolvedArtifactReferences = artifactResolution.count { !it.isUsable }
                            AiBubble(
                                text            = msg.outputPresentation.agentOutput,
                                // GenUI actions must correlate to the durable message id;
                                // the UI-only uid is intentionally not accepted at the trust boundary.
                                messageId       = msg.id.toString(),
                                toolOutputs     = msg.outputPresentation.toolOutputs,
                                messageParts    = msg.messageParts,
                                fileCards       = msg.fileCards,
                                artifactReferences = artifactReferences,
                                artifactProjectId = currentSessionId,
                                agentTag        = msg.agentTag,
                                isProPlan       = isProPlan,
                                traceId         = msg.traceId,
                                hideAvatar      = hideAvatar,
                                onShare         = onShareAiResponse,
                                onSpeak         = onSpeak,
                                execOrigin      = msg.execOrigin,
                                executionSource = msg.executionSource,
                                executionTraceId = msg.executionTraceId,
                                generativeUiTaskId = msg.durableTaskId,
                                generativeUiRunId = msg.durableTaskRunId,
                                executionTraceEntries = msg.executionTraceSnapshot.ifEmpty {
                                    if (msg.executionTraceId == inlineTraceExecutionId) inlineTraceEntries() else emptyList()
                                },
                                executionActivityEvents = msg.executionActivitySnapshot.ifEmpty {
                                    if (msg.executionTraceId == inlineTraceExecutionId) inlineActivityEvents() else emptyList()
                                },
                                executionAttachmentEvidence = msg.attachmentEvidence,
                                executionTraceWorking = inlineTraceWorking && msg.executionTraceId == inlineTraceExecutionId,
                                continuationHops = msg.continuationHops,
                                generativeUiStateStore = generativeUiStateStore,
                                generativeUiEnabled = generativeUiEnabled,
                                conversationContext = perMessageContexts.getOrPut(msg.id) {
                                    CurrentTurnContextResolver.resolve(
                                        messages = turnEvidence,
                                        assistantMessageId = msg.id,
                                    )
                                },
                                onFeedback      = { liked -> onFeedback(msg.uid, liked) },
                                onExportPdf     = onExportPdf,
                                onExportMarkdown = onExportMarkdown,
                                initialFeedback = msg.feedback,
                                onOpenRun       = onOpenRun,
                                onInteractiveAction = onInteractiveAction,
                                onLocalInteractiveAction = onLocalInteractiveAction,
                                onPreviewArtifact = { artifactId -> onNavigate(AiriRoute.artifactPreview(artifactId)) },
                                unresolvedArtifactReferenceCount = unresolvedArtifactReferences,
                            )
                        }
                    }
                }
            }
            ScrollToBottomFab(
                visible  = !isPinnedToBottom,
                onClick  = { scope.launch { listState.scrollToItem(0) } },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp)
            )
        }
    }
}

/**
 * AIRI's approval surface stays in the conversation, next to the live run trace.
 * It is deliberately a presentation layer: the ViewModel remains the only authority
 * that can resolve the suspended confirmation gate.
 */
@Composable
private fun InlineApprovalCard(
    request: AgentState.ConfirmationRequest,
    onApproval: (approved: Boolean, rememberForRun: Boolean) -> Unit,
) {
    val approvalWindowMs = 30_000L
    var remainingMs by remember(request.requestedAtMs) {
        mutableStateOf((request.requestedAtMs + approvalWindowMs - System.currentTimeMillis()).coerceAtLeast(0L))
    }
    var submitted by remember(request.requestedAtMs) { mutableStateOf(false) }

    LaunchedEffect(request.requestedAtMs) {
        while (!submitted && remainingMs > 0L) {
            kotlinx.coroutines.delay(250L)
            remainingMs = (request.requestedAtMs + approvalWindowMs - System.currentTimeMillis()).coerceAtLeast(0L)
        }
        if (!submitted && remainingMs == 0L) {
            submitted = true
            onApproval(false, false)
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
        shape = AIRIShapes.xl,
        color = AiriTheme.surface,
        border = BorderStroke(1.dp, if (request.isDestructive) Color(0xFFFF6B6B).copy(alpha = 0.45f) else CosmicAccent.copy(alpha = 0.45f)),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    imageVector = if (request.isDestructive) Icons.Outlined.Warning else Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = if (request.isDestructive) Color(0xFFFFB300) else CosmicAccent,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.run_approval_title),
                        color = AiriTheme.onBackground,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                    )
                    Text(
                        text = request.actionDisplayName,
                        color = if (request.isDestructive) Color(0xFFFFB300) else CosmicAccent,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                }
                Text(
                    text = stringResource(R.string.run_approval_countdown, (remainingMs / 1000L).toInt().coerceAtLeast(0)),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
            Text(
                text = request.actionDescription,
                color = AiriTheme.onBackground.copy(alpha = 0.72f),
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            if (request.riskSummary.isNotBlank() || request.targetSummary.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    request.riskSummary.takeIf { it.isNotBlank() }?.let {
                        Text(stringResource(R.string.execution_center_approval_risk, it), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                    request.targetSummary.takeIf { it.isNotBlank() }?.let {
                        Text(stringResource(R.string.execution_center_approval_target, it), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    val coordinates = listOf(
                        "task" to request.taskId,
                        "run" to request.runId,
                        "step" to request.stepId,
                        "action" to request.actionId,
                    ).filter { it.second.isNotBlank() }
                    if (coordinates.isNotEmpty()) {
                        Text(
                            text = coordinates.joinToString(" · ") { "${it.first}=${it.second.take(24)}" },
                            color = AiriTheme.onSurfaceVariant.copy(alpha = 0.65f),
                            fontSize = 10.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (request.isDestructive) {
                Text(
                    text = stringResource(R.string.run_approval_irreversible),
                    color = Color(0xFFFF6B6B).copy(alpha = 0.9f),
                    fontSize = 12.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { if (!submitted) { submitted = true; onApproval(false, false) } },
                    enabled = !submitted,
                    modifier = Modifier.weight(1f),
                    shape = AIRIShapes.md,
                    border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.7f)),
                ) { Text(stringResource(R.string.run_approval_deny)) }
                Button(
                    onClick = { if (!submitted) { submitted = true; onApproval(true, false) } },
                    enabled = !submitted,
                    modifier = Modifier.weight(1f),
                    shape = AIRIShapes.md,
                    colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent, contentColor = Color.Black),
                ) { Text(stringResource(R.string.run_approval_allow_once), fontWeight = FontWeight.Bold) }
            }
            if (!request.isDestructive) {
                TextButton(
                    onClick = { if (!submitted) { submitted = true; onApproval(true, true) } },
                    enabled = !submitted,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.run_approval_allow_run)) }
            }
        }
    }
}

@Composable
private fun GenerationStoppedBubble() {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp),
        shape = AIRIShapes.xl,
        color = Color(0xFF3A2E17),
        border = BorderStroke(1.dp, Color(0xFFE0A83B).copy(alpha = 0.55f)),
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.PauseCircleOutline,
                contentDescription = null,
                tint = Color(0xFFFFC857),
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(R.string.exec_generation_cancelled),
                color = Color(0xFFFFD98A),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Start,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun FinalAnswerVerificationBadge(state: FinalAnswerUiState) {
    var expanded by rememberSaveable(state.verified, state.issueCount) { mutableStateOf(false) }
    val positive = state.verified
    val title = stringResource(
        if (positive) R.string.execution_review_passed_title else R.string.execution_review_attention_title
    )
    val subtitle = stringResource(
        if (positive) R.string.execution_review_passed_subtitle else R.string.execution_review_attention_subtitle
    )
    val tint = if (positive) Color(0xFF7AD9A1) else Color(0xFFFFC266)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(tint.copy(alpha = 0.08f))
            .clickable { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (positive) Icons.Outlined.CheckCircle else Icons.Outlined.Info,
                contentDescription = null,
                tint = AiriTheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = AiriTheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(subtitle, color = AiriTheme.onSurfaceVariant, fontSize = 11.sp)
            }
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = stringResource(
                    if (expanded) R.string.execution_review_hide_details else R.string.execution_review_show_details
                ),
                tint = AiriTheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        if (expanded) {
            Column(Modifier.padding(start = 24.dp, top = 6.dp)) {
                if (state.details.isEmpty()) {
                    Text(
                        stringResource(R.string.execution_review_no_details),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp
                    )
                } else {
                    state.details.forEach { detail ->
                        Text(
                            "• ${executionVerificationDetailMessage(detail)}",
                            color = AiriTheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(vertical = 1.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun executionVerificationDetailMessage(detail: String): String = when {
    detail.startsWith("No execution evidence", ignoreCase = true) ->
        stringResource(R.string.execution_review_no_evidence)
    detail.startsWith("One or more plan nodes failed", ignoreCase = true) ->
        stringResource(R.string.execution_review_failed_steps)
    detail.contains("succeeded without an output message", ignoreCase = true) ->
        stringResource(R.string.execution_review_missing_output)
    else -> stringResource(R.string.execution_review_generic_issue)
}

fun Modifier.verticalScrollbar(
    state: LazyListState,
    color: Color = Color.White.copy(alpha = 0.2f),
    width: Dp = 4.dp
): Modifier = this.drawWithContent {
    drawContent()

    val firstVisibleElementIndex = state.layoutInfo.visibleItemsInfo.firstOrNull()?.index
    val totalItemsCount = state.layoutInfo.totalItemsCount

    if (firstVisibleElementIndex != null && totalItemsCount > 0) {
        val elementHeight = size.height / totalItemsCount
        val scrollbarHeight = state.layoutInfo.visibleItemsInfo.size * elementHeight
        val scrollbarOffsetY = firstVisibleElementIndex * elementHeight

        drawRect(
            color = color,
            topLeft = Offset(size.width - width.toPx(), scrollbarOffsetY),
            size = Size(width.toPx(), scrollbarHeight)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun UserBubble(
    text: String,
    imageUri: String? = null,
    attachments: List<ChatAttachment> = emptyList(),
    attachmentManifestItems: List<com.airi.assistant.ui.components.AttachmentPresentationItem> = emptyList(),
    onEdit: () -> Unit = {},
    onDelete: () -> Unit = {},
    voiceRecordingPath: String? = null,
    voiceDurationMs: Long = 0L
) {
    val displayText = remember(text, imageUri) {
        if (imageUri != null) text.replace(Regex("""\s*\n*\[image:[^\]]*\]\s*$"""), "").trim()
        else text
    }
    val context = LocalContext.current
    val haptic  = LocalHapticFeedback.current

    var showContextMenu by remember { mutableStateOf(false) }
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var previewAttachment by remember { mutableStateOf<ChatAttachment?>(null) }
    var isSelectingText by remember { mutableStateOf(false) }
    var isExpanded by rememberSaveable(text, imageUri) { mutableStateOf(false) }
    val isLongMessage = imageUri == null && LongTextAttachmentPolicy.shouldCollapseInline(displayText)
    val renderedText = remember(displayText, isExpanded, isLongMessage) {
        if (!isLongMessage || isExpanded) displayText
        else LongTextAttachmentPolicy.collapsedPreview(displayText)
    }
    // imageUri is the pre-attachment-model compatibility field. Historical
    // messages may expose the same file in the metadata-only manifest, so merge
    // its safe preview source into that richer descriptor instead of rendering
    // a generic legacy card beside the actual filename.
    val legacyImageAttachment = imageUri
        ?.takeIf { it.isNotBlank() }
        ?.takeUnless { attachments.any(ChatAttachment::isVisualImage) }
        ?.let { source ->
        ChatAttachment(
            id = "legacy-image:$source",
            uid = "legacy-image:$source",
            kind = ChatAttachment.Kind.IMAGE,
            uri = Uri.parse(source),
            displayName = stringResource(R.string.attachment_type_image),
            mimeType = "image/*",
        )
    }
    val messageAttachments = remember(attachments, attachmentManifestItems, legacyImageAttachment) {
        val manifestMerge = mergeLegacyImagePreviewIntoManifest(
            manifestItems = attachmentManifestItems,
            legacyImage = legacyImageAttachment?.toAttachmentPresentationItem(
                context = com.airi.assistant.ui.components.AttachmentPresentationContext.MESSAGE,
            ),
        )
        val projected = buildList {
            if (!manifestMerge.legacyPreviewConsumed) legacyImageAttachment?.let(::add)
            addAll(attachments)
        }.map { it.toAttachmentPresentationItem(context = com.airi.assistant.ui.components.AttachmentPresentationContext.MESSAGE) }
        deduplicateAttachmentPresentationItems(projected + manifestMerge.items)
    }
    val bubbleGesture = if (isSelectingText) {
        Modifier
    } else {
        Modifier.combinedClickable(
            onClick = { },
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                showContextMenu = true
            }
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val bubbleMaxWidth = minOf(640.dp, maxWidth * 0.78f)
            val expansionDescription = stringResource(
                if (isExpanded) R.string.show_less else R.string.show_more
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = ChatPresentationPolicy.userBubbleArrangement()
            ) {
                Box {
                    Column(
                        modifier = Modifier
                            .widthIn(max = bubbleMaxWidth)
                            .wrapContentWidth()
                            .clip(AIRIShapes.userBubble)
                            .background(AiriTheme.surfaceVariant)
                            .then(bubbleGesture)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                    // Voice message display
                    if (voiceRecordingPath != null && voiceDurationMs > 0) {
                        com.airi.assistant.ui.components.VoiceMessageBubble(
                            durationMs  = voiceDurationMs,
                            isPlaying   = false,
                            progress    = 0f,
                            onPlayPause = { /* playback handled by parent */ },
                            modifier    = Modifier.padding(vertical = 4.dp)
                        )
                    }
                    if (displayText.isNotBlank()) {
                        CompositionLocalProvider(LocalLayoutDirection provides chatTextDirection(displayText)) {
                            if (isSelectingText) {
                                SelectionContainer {
                                    BidiAwareMarkdownRenderer(
                                        text = displayText,
                                        textColor = AiriTheme.onSurface,
                                        fillWidth = false
                                    )
                                }
                            } else {
                                BidiAwareMarkdownRenderer(
                                    text = renderedText,
                                    textColor = AiriTheme.onSurface,
                                    fillWidth = false
                                )
                            }
                        }
                    }
                    if (isLongMessage) {
                        TextButton(
                            onClick = { isExpanded = !isExpanded },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            modifier = Modifier.semantics {
                                contentDescription = expansionDescription
                            }
                        ) {
                            Text(
                                stringResource(if (isExpanded) R.string.show_less else R.string.show_more),
                                color = CosmicAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    }
                }

                // A bottom sheet keeps the actions reachable on small screens,
                // avoids edge clipping in RTL, and gives destructive actions a
                // separate visual and confirmation boundary.
                if (showContextMenu) {
                    ModalBottomSheet(
                        onDismissRequest = { showContextMenu = false },
                        containerColor = AiriTheme.surface,
                        contentColor = AiriTheme.onBackground,
                        tonalElevation = 8.dp,
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        dragHandle = {
                            Box(
                                modifier = Modifier
                                    .padding(top = 12.dp, bottom = 4.dp)
                                    .size(width = 36.dp, height = 4.dp)
                                    .clip(CircleShape)
                                    .background(AiriTheme.onSurfaceVariant.copy(alpha = 0.45f))
                            )
                        },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.chat_message_actions),
                                color = AiriTheme.onBackground,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp, bottom = 2.dp)
                                    .semantics { heading() },
                            )
                            if (displayText.isNotBlank()) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = AIRIShapes.md,
                                    color = AiriTheme.surfaceVariant,
                                    border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.35f)),
                                ) {
                                    Text(
                                        text = displayText,
                                        color = AiriTheme.onSurfaceVariant,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 11.dp),
                                    )
                                }
                                Surface(
                                    onClick = {
                                        showContextMenu = false
                                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("AIRI", displayText))
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                    shape = AIRIShapes.md,
                                    color = Color.Transparent,
                                ) {
                                    ListItem(
                                        headlineContent = { Text(stringResource(R.string.copy), fontSize = 15.sp) },
                                        leadingContent = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    )
                                }
                                Surface(
                                    onClick = { showContextMenu = false; onEdit() },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                    shape = AIRIShapes.md,
                                    color = Color.Transparent,
                                ) {
                                    ListItem(
                                        headlineContent = { Text(stringResource(R.string.edit), fontSize = 15.sp) },
                                        leadingContent = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    )
                                }
                                Surface(
                                    onClick = { showContextMenu = false; isSelectingText = true },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                    shape = AIRIShapes.md,
                                    color = Color.Transparent,
                                ) {
                                    ListItem(
                                        headlineContent = { Text(stringResource(R.string.select_text), fontSize = 15.sp) },
                                        leadingContent = { Icon(Icons.Outlined.TextFields, contentDescription = null) },
                                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    )
                                }
                                Surface(
                                    onClick = { showContextMenu = false; shareAiResponse(context, displayText) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                    shape = AIRIShapes.md,
                                    color = Color.Transparent,
                                ) {
                                    ListItem(
                                        headlineContent = { Text(stringResource(R.string.share), fontSize = 15.sp) },
                                        leadingContent = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    )
                                }
                            }
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 4.dp),
                                color = AiriTheme.outline.copy(alpha = 0.35f),
                            )
                            Surface(
                                onClick = {
                                    showContextMenu = false
                                    showDeleteConfirmation = true
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                shape = AIRIShapes.md,
                                color = SemanticError.copy(alpha = 0.08f),
                            ) {
                                ListItem(
                                    headlineContent = {
                                        Text(stringResource(R.string.delete), color = SemanticError, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    },
                                    leadingContent = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = SemanticError) },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }
            if (messageAttachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = ChatPresentationPolicy.userBubbleArrangement(),
                ) {
                    UnifiedAttachmentItemCollection(
                        items = messageAttachments,
                        modifier = Modifier.widthIn(max = bubbleMaxWidth),
                        compact = false,
                        plainImage = true,
                        context = com.airi.assistant.ui.components.AttachmentPresentationContext.MESSAGE,
                        onOpen = { item ->
                            val ref = item.sourceReference
                            if (ref?.owner == "chat") {
                                buildList {
                                    legacyImageAttachment?.let(::add)
                                    addAll(attachments)
                                }.firstOrNull { it.uid == ref.referenceId }?.let {
                                    previewAttachment = it.copy(displayName = item.displayName)
                                }
                            }
                        },
                    )
                }
            }
        }
        previewAttachment?.let { attachment ->
            AttachmentPreviewDialog(
                attachment = attachment,
                onDismiss = { previewAttachment = null },
            )
        }
        if (showDeleteConfirmation) {
            AlertDialog(
                onDismissRequest = { showDeleteConfirmation = false },
                containerColor = AiriTheme.surface,
                shape = AIRIShapes.xl,
                icon = {
                    Icon(Icons.Outlined.Delete, contentDescription = null, tint = SemanticError)
                },
                title = {
                    Text(stringResource(R.string.chat_message_delete_title), color = AiriTheme.onBackground)
                },
                text = {
                    Text(stringResource(R.string.chat_message_delete_body), color = AiriTheme.onSurfaceVariant)
                },
                confirmButton = {
                    TextButton(onClick = { showDeleteConfirmation = false; onDelete() }) {
                        Text(stringResource(R.string.delete), color = SemanticError, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteConfirmation = false }) {
                        Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                    }
                },
            )
        }
}

@Composable
private fun AiResponseTurn(
    traceExecutionId: String,
    traceEntries: List<ExecutionTraceEvent>,
    activityEvents: List<com.airi.assistant.ui.activity.ActivityEvent>,
    traceWorking: Boolean,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (traceWorking || traceEntries.isNotEmpty() || activityEvents.isNotEmpty()) {
            InlineExecutionTrace(
                executionId = traceExecutionId,
                entries = traceEntries,
                isWorking = traceWorking,
                activityEvents = activityEvents,
            )
        }
        content()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberContentUnitActionHandler(
    onShare: (String) -> Unit,
    onFullscreen: (String) -> Unit = {},
): (ContentTarget, ContentUnitAction) -> Unit {
    val context = LocalContext.current
    var pendingSaveTarget by remember { mutableStateOf<ContentTarget.Block?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val target = pendingSaveTarget
        pendingSaveTarget = null
        if (uri != null && target != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(target.source.toByteArray(Charsets.UTF_8))
                } ?: error("No output stream")
                android.widget.Toast.makeText(context, R.string.artifact_saved, android.widget.Toast.LENGTH_SHORT).show()
            }.onFailure {
                android.widget.Toast.makeText(context, R.string.artifact_save_failed, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    return remember(context, onShare, onFullscreen, saveLauncher) {
        { target, action ->
            if (target.canPerform(action)) {
                when (action) {
                    ContentUnitAction.COPY -> {
                        val copied = ContentPlatformActions.copyPlainText(context, "AIRI", target.copyPayload)
                        android.widget.Toast.makeText(
                            context,
                            if (copied) R.string.artifact_copied else R.string.artifact_copy_failed,
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                    ContentUnitAction.SHARE -> onShare(target.sharePayload)
                    ContentUnitAction.SAVE -> {
                        val block = target as? ContentTarget.Block
                        if (block != null) {
                            pendingSaveTarget = block
                            saveLauncher.launch("airi-${block.language?.ifBlank { "text" } ?: "text"}.txt")
                        }
                    }
                    ContentUnitAction.EXPAND -> Unit
                    ContentUnitAction.FULLSCREEN -> onFullscreen(target.source)
                    ContentUnitAction.SPEAK,
                    ContentUnitAction.EXPORT_PDF,
                    ContentUnitAction.EXPORT_MARKDOWN -> Unit
                }
            }
        }
    }
}

/** Keeps the execution story adjacent to the assistant result when there is room. */
@Composable
private fun TraceAndContent(
    traceExecutionId: String?,
    traceEntries: List<ExecutionTraceEvent>,
    activityEvents: List<com.airi.assistant.ui.activity.ActivityEvent>,
    traceWorking: Boolean,
    attachmentEvidence: List<com.airi.assistant.execution.AttachmentDeliveryEvidence> = emptyList(),
    content: @Composable () -> Unit,
) {
    val hasTrace = !traceExecutionId.isNullOrBlank() &&
        (traceWorking || traceEntries.isNotEmpty() || activityEvents.isNotEmpty())
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val sideBySide = hasTrace && maxWidth >= 640.dp
        if (sideBySide) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(modifier = Modifier.weight(0.32f)) {
                    InlineExecutionTrace(
                        executionId = traceExecutionId!!,
                        entries = traceEntries,
                        isWorking = traceWorking,
                        activityEvents = activityEvents,
                        attachmentEvidence = attachmentEvidence,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(0.68f)
                        .border(1.dp, AiriTheme.outline.copy(alpha = 0.12f), AIRIShapes.md)
                        .padding(horizontal = 6.dp),
                ) { content() }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (hasTrace) {
                    InlineExecutionTrace(
                        executionId = traceExecutionId!!,
                        entries = traceEntries,
                        isWorking = traceWorking,
                        activityEvents = activityEvents,
                        attachmentEvidence = attachmentEvidence,
                    )
                }
                content()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AiBubble(
    text: String,
    messageId: String = "",
    toolOutputs: List<AssistantToolOutput> = emptyList(),
    messageParts: List<com.airi.assistant.memory.entity.ChatMessagePart> = emptyList(),
    fileCards: List<AgentFileCard> = emptyList(),
    artifactReferences: List<com.airi.assistant.workspace.ArtifactManager.Artifact> = emptyList(),
    artifactProjectId: String = "",
    unresolvedArtifactReferenceCount: Int = 0,
    agentTag: String? = null,
    isProPlan: Boolean = false,
    traceId: String? = null,
    hideAvatar: Boolean = false,
    onShare: (String) -> Unit = {},
    onSpeak: (String) -> Unit = {},
    execOrigin: com.airi.assistant.execution.ExecOrigin = com.airi.assistant.execution.ExecOrigin.NONE,
    executionSource: String? = null,
    executionTraceId: String? = null,
    generativeUiTaskId: String? = null,
    generativeUiRunId: String? = null,
    executionTraceEntries: List<ExecutionTraceEvent> = emptyList(),
    executionActivityEvents: List<com.airi.assistant.ui.activity.ActivityEvent> = emptyList(),
    executionAttachmentEvidence: List<com.airi.assistant.execution.AttachmentDeliveryEvidence> = emptyList(),
    executionTraceWorking: Boolean = false,
    continuationHops: Int = 0,
    conversationContext: AssistantConversationContext = AssistantConversationContext(),
    initialFeedback: Int = 0,
    generativeUiStateStore: com.airi.assistant.ui.generative.GenerativeUiStateStore? = null,
    generativeUiEnabled: Boolean = true,

    onFeedback: (liked: Boolean) -> Unit = {},
    onExportPdf: (String) -> Unit = {},
    onExportMarkdown: (String) -> Unit = {},
    onInteractiveAction: (com.airi.assistant.ui.generative.GenerativeUiAction) -> Unit = {},
    onLocalInteractiveAction: (com.airi.assistant.ui.generative.GenerativeUiAction) -> Unit = {},
    onPreviewArtifact: (String) -> Unit = {},
    /** Opens the run screen for a trace id. When null, the legacy expandable badge is shown. */
    onOpenRun: ((String) -> Unit)? = null,
) {
    val context   = LocalContext.current
    val haptic    = LocalHapticFeedback.current
    val allTraces by com.airi.assistant.ai.agent.trace.AgentTraceManager.instance.traces.collectAsStateWithLifecycle()
    val trace = remember(traceId, allTraces) {
        if (traceId != null) allTraces.find { it.id == traceId } else null
    }
    val runCard = remember(trace) { trace?.let { com.airi.assistant.ui.run.buildRunCardModel(it) } }
    var traceExpanded by remember { mutableStateOf(false) }
    var showContextMenu by remember { mutableStateOf(false) }
    var isSelectingText by remember { mutableStateOf(false) }
    var pendingExternalLink by remember { mutableStateOf<AssistantLink?>(null) }
    fun handleAssistantLink(link: AssistantLink) {
        when {
            link.isExternal -> pendingExternalLink = link
            link.kind == AssistantLink.Kind.LOCAL_CONTENT || link.kind == AssistantLink.Kind.LOCAL_FILE -> {
                if (!ContentPlatformActions.launchLocalLink(context, link)) {
                    android.widget.Toast.makeText(context, R.string.assistant_link_local_unavailable, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            link.kind == AssistantLink.Kind.INTERNAL_AIRI -> {
                when (link.uri.host?.lowercase()) {
                    "artifact" -> link.uri.path.orEmpty().split('/').filter(String::isNotBlank).lastOrNull()?.let { onPreviewArtifact(java.net.URLDecoder.decode(it, Charsets.UTF_8.name())) }
                    "agent" -> if (link.uri.path.orEmpty().split('/').filter(String::isNotBlank).firstOrNull() == "run") {
                        link.uri.path.orEmpty().split('/').filter(String::isNotBlank).getOrNull(1)?.let { onOpenRun?.invoke(java.net.URLDecoder.decode(it, Charsets.UTF_8.name())) }
                    }
                    else -> android.widget.Toast.makeText(context, R.string.assistant_link_open_failed, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            link.kind == AssistantLink.Kind.INTERNAL_ANCHOR -> {
                android.widget.Toast.makeText(
                    context,
                    context.getString(R.string.assistant_link_anchor_target, link.raw.removePrefix("#")),
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    val handleContentAction = rememberContentUnitActionHandler(
        onShare = onShare,
        onFullscreen = {},
    )
    val adaptivePlan = remember(text) { AdaptiveContentPolicy.plan(text) }
    val messageTarget = remember(messageId, text, adaptivePlan.messageActions) {
        ContentTarget.Message(messageId = messageId, source = text, actions = adaptivePlan.messageActions)
    }
    fun performMessageAction(action: ContentUnitAction) {
        if (!messageTarget.canPerform(action)) return
        when (action) {
            ContentUnitAction.COPY -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val copied = ContentPlatformActions.copyPlainText(context, "AIRI", messageTarget.copyPayload)
                android.widget.Toast.makeText(
                    context,
                    if (copied) R.string.artifact_copied else R.string.artifact_copy_failed,
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
            ContentUnitAction.SPEAK -> onSpeak(messageTarget.source)
            ContentUnitAction.SHARE -> onShare(messageTarget.source)
            ContentUnitAction.EXPORT_PDF -> onExportPdf(messageTarget.source)
            ContentUnitAction.EXPORT_MARKDOWN -> onExportMarkdown(messageTarget.source)
            ContentUnitAction.SAVE,
            ContentUnitAction.EXPAND,
            // Fullscreen is handled by the content-unit action handler above; this legacy
            // message-level dispatcher must remain exhaustive without duplicating that route.
            ContentUnitAction.FULLSCREEN -> Unit
        }
    }
    val textDirection = remember(text) { chatTextDirection(text) }
    val avatarAtEnd = remember(text) { ChatPresentationPolicy.assistantAvatarAtEnd(text) }
    val genUiArtifactReferences = remember(artifactReferences) {
        artifactReferences.mapNotNull { artifact ->
            artifact.contentHash.takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }?.let { hash ->
                com.airi.assistant.ui.generative.GenUiArtifactReference(artifact.id, artifact.projectId, hash)
            }
        }
    }
    val responseGesture = if (isSelectingText) {
        Modifier
    } else {
        Modifier.combinedClickable(
            onClick = { },
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                showContextMenu = true
            }
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) {
        if (!hideAvatar) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                // Arrangement.End follows the ambient RTL direction and can
                // put the header on the physical left. Keep the Arabic AIRI
                // header on the same physical side as its reply.
                horizontalArrangement = if (avatarAtEnd) {
                    Arrangement.Absolute.Right
                } else {
                    Arrangement.Absolute.Left
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!avatarAtEnd) {
                    Image(
                        painter = painterResource(R.mipmap.ic_launcher_foreground),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = stringResource(R.string.app_name),
                    color = AiriTheme.onSurface,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = AIRIShapes.sm,
                    color = AiriTheme.surfaceVariant,
                    border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.55f)),
                ) {
                    Text(
                        text = stringResource(
                            if (isProPlan) R.string.plan_pro_badge
                            else R.string.plan_free_badge
                        ),
                        color = if (isProPlan) SemanticSuccess else AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                if (avatarAtEnd) {
                    Spacer(Modifier.width(8.dp))
                    Image(
                        painter = painterResource(R.mipmap.ic_launcher_foreground),
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        // Audit 5.7: collapse very long replies so one LazyColumn item stays cheap to measure.
        var longReplyExpanded by remember(messageId) { mutableStateOf(false) }
        val longReplyCollapsed = !longReplyExpanded && LongResponseCollapsePolicy.shouldCollapse(text)
        val displayText = remember(text, longReplyCollapsed) {
            if (longReplyCollapsed) LongResponseCollapsePolicy.collapsedPrefix(text) else text
        }
        TraceAndContent(
            traceExecutionId = executionTraceId,
            traceEntries = executionTraceEntries,
            activityEvents = executionActivityEvents,
            traceWorking = executionTraceWorking,
            attachmentEvidence = executionAttachmentEvidence,
        ) {
                Box {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(responseGesture)
                            .padding(horizontal = 2.dp, vertical = 2.dp)
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides textDirection) {
                            val renderContent: @Composable () -> Unit = {
                                ContentAwareMessageRenderer(
                                    text = displayText,
                                    modifier = Modifier.fillMaxWidth(),
                                    messageId = messageId,
                                    toolOutputs = toolOutputs,
                                    messageParts = messageParts,
                                    conversationContext = conversationContext,
                                    onContentAction = handleContentAction,
                                    onLinkClick = ::handleAssistantLink,
                                    onCopyResult = { payload ->
                                        val copied = ContentPlatformActions.copyPlainText(context, "AIRI", payload)
                                        android.widget.Toast.makeText(
                                            context,
                                            if (copied) R.string.artifact_copied else R.string.artifact_copy_failed,
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                        copied
                                    },
                                    onGenerativeUiAction = onInteractiveAction,
                                    onLocalGenerativeUiAction = onLocalInteractiveAction,
                                    generativeUiExecutionId = executionTraceId,
                                    generativeUiTaskId = generativeUiTaskId,
                                    generativeUiRunId = generativeUiRunId,
                                    generativeUiStateStore = generativeUiStateStore,
                                    generativeUiEnabled = generativeUiEnabled,
                                    artifactProjectId = artifactProjectId,
                                    artifactManager = ServiceLocator.artifactManager,
                                    onOpenArtifact = onPreviewArtifact,
                                    genUiArtifactReferences = genUiArtifactReferences,
                                )
                            }
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (isSelectingText) SelectionContainer { renderContent() } else renderContent()
                                if (longReplyCollapsed) {
                                    TextButton(onClick = { longReplyExpanded = true }) {
                                        Text(stringResource(R.string.show_more), color = AiriTheme.primary)
                                    }
                                }
                            }
                        }
                    }

                    DropdownMenu(
                        expanded = showContextMenu,
                        onDismissRequest = { showContextMenu = false },
                        modifier = Modifier.background(AiriTheme.surfaceVariant)
                    ) {
                        if (messageTarget.canPerform(ContentUnitAction.COPY)) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.copy), color = AiriTheme.onBackground) },
                                leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, tint = AiriTheme.onBackground.copy(0.7f), modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    showContextMenu = false
                                    performMessageAction(ContentUnitAction.COPY)
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.select_text), color = AiriTheme.onBackground) },
                            leadingIcon = { Icon(Icons.Outlined.TextFields, null, tint = AiriTheme.onBackground.copy(0.7f), modifier = Modifier.size(16.dp)) },
                            onClick = {
                                showContextMenu = false
                                isSelectingText = true
                            }
                        )
                        Divider(color = AiriTheme.onBackground.copy(alpha = 0.08f))
                        if (messageTarget.canPerform(ContentUnitAction.EXPORT_PDF)) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.chat_export_pdf), color = AiriTheme.onBackground) },
                                leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, null, tint = AiriTheme.onBackground.copy(0.7f), modifier = Modifier.size(16.dp)) },
                                onClick = { showContextMenu = false; performMessageAction(ContentUnitAction.EXPORT_PDF) }
                            )
                        }
                        if (messageTarget.canPerform(ContentUnitAction.EXPORT_MARKDOWN)) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.chat_export_markdown), color = AiriTheme.onBackground) },
                                leadingIcon = { Icon(Icons.Outlined.Description, null, tint = AiriTheme.onBackground.copy(0.7f), modifier = Modifier.size(16.dp)) },
                                onClick = { showContextMenu = false; performMessageAction(ContentUnitAction.EXPORT_MARKDOWN) }
                            )
                        }
                    }
                }

                // Item 7: files the agent wrote this turn, with Save / Share / Open.
                if (fileCards.isNotEmpty()) {
                    AgentFileCards(
                        cards = fileCards,
                        modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp),
                    )
                }
                if (artifactReferences.isNotEmpty()) {
                    ArtifactReferenceCards(
                        artifacts = artifactReferences,
                        onPreview = onPreviewArtifact,
                        unresolvedReferenceCount = unresolvedArtifactReferenceCount,
                        modifier = Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp),
                    )
                }

                if (continuationHops > 0) {
                    Text(
                        text = stringResource(R.string.chat_auto_continued, continuationHops),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                    )
                }

                // Reply actions stay directly on the chat surface without the
                // previous enclosing bubble/container.
                Row(
                    modifier = Modifier
                        .padding(start = 2.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    // Speak
                    if (messageTarget.canPerform(ContentUnitAction.SPEAK)) {
                        IconButton(onClick = { performMessageAction(ContentUnitAction.SPEAK) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.VolumeUp, contentDescription = stringResource(R.string.speak_to_airi), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
                        }
                    }
                    // More actions
                    IconButton(onClick = { showContextMenu = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Outlined.MoreHoriz, contentDescription = stringResource(R.string.more_options), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                    }
                    // Copy full message — deliberately separate from unit copy actions.
                    if (messageTarget.canPerform(ContentUnitAction.COPY)) {
                        IconButton(onClick = {
                            performMessageAction(ContentUnitAction.COPY)
                        }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.copy), tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
                        }
                    }
                }

                // Agent run card (Part 5 §1): real step count, opens the run screen; none without tools.
                if (runCard != null && onOpenRun != null) {
                    Spacer(Modifier.height(6.dp))
                    com.airi.assistant.ui.run.RunCard(model = runCard, onOpen = { onOpenRun(runCard.runId) })
                } else if (trace != null && onOpenRun == null) {
                    Spacer(Modifier.height(6.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AIRIShapes.sm)
                            .background(CosmicAccent.copy(alpha = 0.07f))
                            .border(0.5.dp, if (trace.hasErrors) Color(0xFFFF5252).copy(0.35f) else CosmicAccent.copy(0.3f), AIRIShapes.sm)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { traceExpanded = !traceExpanded }.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(12.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = " ${agentTag ?: "Agent"} · ${trace.stepCount} ${if (traceExpanded) "▲" else "▼"}",
                                    color = CosmicAccent.copy(0.85f), fontSize = 10.sp, fontWeight = FontWeight.Medium
                                )
                            }
                            Icon(
                                if (trace.success) Icons.Outlined.CheckCircle else Icons.Outlined.Error,
                                contentDescription = null,
                                tint = AiriTheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        if (traceExpanded) {
                            Divider(color = AiriTheme.onBackground.copy(0.05f))
                            Column(modifier = Modifier.padding(10.dp)) {
                                trace.steps.forEachIndexed { i, step ->
                                    Row(modifier = Modifier.padding(vertical = 2.dp)) {
                                        Text("${i+1}.", color = CosmicAccent.copy(0.6f), fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(14.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(step.displayName, color = AiriTheme.onBackground.copy(0.85f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                            val detail = step.error ?: step.outputSummary.take(80)
                                            if (detail.isNotBlank()) Text(detail, color = if (step.error != null) Color(0xFFFF5252).copy(0.8f) else Color.White.copy(0.4f), fontSize = 10.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (trace == null && agentTag != null) {
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier.clip(AIRIShapes.xl).background(CosmicAccent.copy(0.12f))
                            .border(0.5.dp, CosmicAccent.copy(0.35f), AIRIShapes.xl).padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(" $agentTag", color = CosmicAccent.copy(0.85f), fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (execOrigin.isVisible) {
                    Spacer(Modifier.height(3.dp))
                    ExecOriginBadge(origin = execOrigin, source = executionSource)
                }
            }
        }
    pendingExternalLink?.let { link ->
        ExternalLinkWarningDialog(
            link = link,
            onDismiss = { pendingExternalLink = null },
            onContinue = {
                pendingExternalLink = null
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link.uri.toString())).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val opened = runCatching {
                    if (intent.resolveActivity(context.packageManager) == null) false
                    else { context.startActivity(intent); true }
                }.getOrDefault(false)
                if (!opened) {
                    android.widget.Toast.makeText(context, R.string.assistant_link_open_failed, android.widget.Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}

@Composable
private fun CameraXCaptureDialog(
    outputFile: File,
    onUsePhoto: (Uri) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    val imageCapture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build() }
    var lens by rememberSaveable { mutableStateOf(CameraCaptureSupport.Lens.BACK) }
    var torchEnabled by rememberSaveable { mutableStateOf(false) }
    var captured by rememberSaveable { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    val outputUri = remember(outputFile) {
        runCatching { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outputFile) }.getOrNull()
    }

    DisposableEffect(lifecycleOwner, lens) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val executor = ContextCompat.getMainExecutor(context)
        val listener = Runnable {
            runCatching {
                val provider = providerFuture.get()
                provider.unbindAll()
                val selector = if (lens == CameraCaptureSupport.Lens.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                boundCamera = provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
                boundCamera?.cameraControl?.enableTorch(torchEnabled)
            }
        }
        providerFuture.addListener(listener, executor)
        onDispose { runCatching { providerFuture.get().unbindAll() }; boundCamera = null }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.camera_capture_title), color = Color.White, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.cancel), tint = Color.White) }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (captured && outputUri != null) {
                        AsyncImage(model = outputUri, contentDescription = stringResource(R.string.camera_capture_title), modifier = Modifier.fillMaxSize())
                    } else {
                        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    if (!captured) {
                        IconButton(onClick = {
                            torchEnabled = !torchEnabled
                            boundCamera?.cameraControl?.enableTorch(torchEnabled)
                        }) {
                            Icon(Icons.Outlined.FlashOn, contentDescription = stringResource(if (torchEnabled) R.string.camera_capture_flash_off else R.string.camera_capture_flash_on), tint = if (torchEnabled) Color.Yellow else Color.White)
                        }
                        FloatingActionButton(onClick = {
                            val options = ImageCapture.OutputFileOptions.Builder(outputFile).build()
                            imageCapture.takePicture(options, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) { captured = CameraCaptureSupport.isUsableResult(true, outputFile) }
                                override fun onError(exception: ImageCaptureException) { outputFile.delete() }
                            })
                        }) { Icon(Icons.Default.CameraAlt, contentDescription = stringResource(R.string.take_photo)) }
                        IconButton(onClick = { lens = CameraCaptureSupport.nextLens(lens) }) {
                            Icon(Icons.Outlined.Cameraswitch, contentDescription = stringResource(R.string.camera_capture_switch_lens), tint = Color.White)
                        }
                    } else {
                        TextButton(onClick = { outputFile.delete(); captured = false }) { Text(stringResource(R.string.camera_capture_retake), color = Color.White) }
                        Button(onClick = { outputUri?.let(onUsePhoto) ?: onDismiss() }) { Text(stringResource(R.string.camera_capture_use_photo)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExternalLinkWarningDialog(
    link: AssistantLink,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = AIRIShapes.xl,
            color = AiriTheme.surface,
            border = BorderStroke(1.dp, Color(0xFFFFB74D).copy(alpha = 0.55f)),
            tonalElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(shape = CircleShape, color = Color(0xFFFFB74D).copy(alpha = 0.16f)) {
                        Icon(Icons.Outlined.OpenInNew, contentDescription = null, tint = Color(0xFFFFB74D), modifier = Modifier.padding(9.dp).size(22.dp))
                    }
                    Text(stringResource(R.string.assistant_link_warning_title), color = AiriTheme.onBackground, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
                Text(stringResource(R.string.assistant_link_warning_body), color = AiriTheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp)
                Surface(shape = AIRIShapes.md, color = AiriTheme.surfaceVariant, border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.35f))) {
                    Text(stringResource(R.string.assistant_link_warning_destination, link.displayValue), color = AiriTheme.onBackground, fontSize = 13.sp, modifier = Modifier.padding(12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f), shape = AIRIShapes.md) {
                        Text(stringResource(R.string.assistant_link_cancel))
                    }
                    Button(onClick = onContinue, modifier = Modifier.weight(1f), shape = AIRIShapes.md, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB74D), contentColor = Color.Black)) {
                        Text(stringResource(R.string.assistant_link_continue), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExecutionErrorBubble(
    error: ExecutionErrorProjection,
    onRetry: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val message = error.messageResId?.let { stringResource(it) } ?: error.message
    val stageLabel = stringResource(
        when (error.stage) {
            ExecutionFailureStage.PREPARATION -> R.string.chat_execution_stage_preparation
            ExecutionFailureStage.AGENT_LOOP -> R.string.chat_execution_stage_agent
            ExecutionFailureStage.PROVIDER -> R.string.chat_execution_stage_provider
            ExecutionFailureStage.RESPONSE -> R.string.chat_execution_stage_response
            ExecutionFailureStage.ATTACHMENT -> R.string.chat_execution_stage_attachment
            ExecutionFailureStage.LOCAL_INFERENCE,
            ExecutionFailureStage.TOOL,
            ExecutionFailureStage.PERSISTENCE -> R.string.chat_execution_stage_agent
        }
    )
    val stageSummary = stringResource(R.string.chat_execution_stopped_at, stageLabel)
    val retryAfterSeconds = error.retryAfterMs?.takeIf { it > 0L }?.let {
        ((it - 1L) / 1_000L + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }
    val recoveryInstruction = when (error.recoveryAction) {
        com.airi.assistant.execution.ExecutionFailure.RecoveryAction.NONE ->
            if (error.retryable) stringResource(R.string.chat_execution_recovery_retry_available) else null
        com.airi.assistant.execution.ExecutionFailure.RecoveryAction.RETRY_AFTER_DELAY -> when {
            retryAfterSeconds != null -> stringResource(R.string.chat_execution_recovery_retry_after_delay, retryAfterSeconds)
            error.retryable -> stringResource(R.string.chat_execution_recovery_retry_available)
            else -> stringResource(R.string.chat_execution_recovery_retry_when_available)
        }
        com.airi.assistant.execution.ExecutionFailure.RecoveryAction.CHANGE_PROVIDER ->
            stringResource(R.string.chat_execution_recovery_change_provider)
        com.airi.assistant.execution.ExecutionFailure.RecoveryAction.FIX_CREDENTIALS ->
            stringResource(R.string.chat_execution_recovery_fix_credentials)
        com.airi.assistant.execution.ExecutionFailure.RecoveryAction.SELECT_MODEL ->
            stringResource(R.string.chat_execution_recovery_select_model)
        com.airi.assistant.execution.ExecutionFailure.RecoveryAction.REDUCE_CONTEXT ->
            stringResource(R.string.chat_execution_recovery_reduce_context)
        com.airi.assistant.execution.ExecutionFailure.RecoveryAction.REVIEW_REQUEST ->
            stringResource(R.string.chat_execution_recovery_review_request)
        com.airi.assistant.execution.ExecutionFailure.RecoveryAction.VERIFY_BEFORE_RETRY ->
            stringResource(R.string.chat_execution_recovery_verify_before_retry)
        com.airi.assistant.execution.ExecutionFailure.RecoveryAction.START_NEW_REQUEST ->
            stringResource(R.string.chat_execution_recovery_start_new_request)
        com.airi.assistant.execution.ExecutionFailure.RecoveryAction.REOPEN_APP ->
            stringResource(R.string.chat_execution_recovery_reopen_app)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.Absolute.Left,
        verticalAlignment = Alignment.Top
    ) {
        Image(
            painter = painterResource(R.mipmap.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier.size(28.dp)
        )
        Spacer(Modifier.width(8.dp))
        Surface(
            modifier = Modifier.weight(1f).widthIn(max = 680.dp),
            shape = AIRIShapes.md,
            color = AiriTheme.surfaceVariant,
            border = BorderStroke(1.dp, SemanticError.copy(alpha = 0.24f))
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = AiriTheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = message,
                        color = AiriTheme.onBackground,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
                Text(
                    text = stageSummary,
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
                val code = error.failureCode ?: error.failureType?.name ?: "INTERNAL_ERROR"
                Text(
                    text = stringResource(R.string.chat_execution_error_code, code),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                if (error.detail.isNotBlank()) {
                    // Sanitized provider reason (no keys/URLs), e.g. "HTTP 400: ...".
                    Text(
                        text = PrivacyGuard.redactForTrace(error.detail, 240),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
                if (error.toolFailures.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_execution_tool_failure_summary),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                if (recoveryInstruction != null) {
                    Text(
                        text = recoveryInstruction,
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                if (error.providerPauseActionRequired) {
                    Text(
                        text = stringResource(R.string.chat_execution_provider_pause_action),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
                if (error.partialResponseSaved) {
                    Text(
                        text = stringResource(R.string.chat_partial_response_saved),
                        color = AiriTheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString("$code\n$message\n${error.detail}"))
                    }) {
                        Text(stringResource(R.string.chat_execution_copy_details))
                    }
                    TextButton(onClick = onRetry) {
                        Text(stringResource(R.string.chat_execution_retry))
                    }
                }
            }
        }
    }
}

@Composable
fun AiStreamingBubble(
    text: String,
    messageId: String = "streaming-active",
    conversationContext: AssistantConversationContext = AssistantConversationContext(),
    onShare: (String) -> Unit = {},
    onLinkClick: ((AssistantLink) -> Unit)? = null,
) {
    val handleContentAction = rememberContentUnitActionHandler(onShare)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = ChatPresentationPolicy.assistantBubbleArrangement(),
        verticalAlignment = Alignment.Top
    ) {
        Image(
            painter = painterResource(R.mipmap.ic_launcher_foreground),
            contentDescription = stringResource(R.string.app_name),
            modifier = Modifier.size(28.dp)
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp).padding(top = 1.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                    CompositionLocalProvider(LocalLayoutDirection provides chatTextDirection(text)) {
                        ContentAwareMessageRenderer(
                            text = text,
                            // The cursor is a sibling in this Row. A full-width
                            // child would consume the row before the cursor is
                            // measured, making it wrap or disappear at the
                            // trailing edge during streaming.
                            modifier = Modifier.weight(1f),
                            isStreaming = true,
                            messageId = messageId,
                            conversationContext = conversationContext,
                            onContentAction = handleContentAction,
                            onLinkClick = onLinkClick,
                        )
                    }
                    BlinkingCursor()
                }
            }
        }
    }
@Composable
private fun AiriThinkingRow(label: String) {
    val animationsEnabled = ValueAnimator.areAnimatorsEnabled()
    // In RTL Arabic, the AIRI mark is the visual first element on the right,
    // followed by the thinking label. LTR locales keep the same semantic order.
    CompositionLocalProvider(LocalLayoutDirection provides LocalLayoutDirection.current) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
                    .semantics { contentDescription = label },
            // Do not use Arrangement.End here: in an RTL composition it is
            // the physical left. AIRI's thinking indicator belongs to the
            // same physical side as its reply/header.
            horizontalArrangement = Arrangement.Absolute.Right,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(R.mipmap.ic_launcher_foreground),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(5.dp))
            ThinkingAnimation(
                modifier = Modifier,
                stageText = label,
                animate = animationsEnabled,
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun AiriThinkingDots() {
    val generatingDescription = stringResource(R.string.cd_airi_generating_response)
    Row(
        modifier = Modifier.semantics { contentDescription = generatingDescription }.padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(3) {
            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(CosmicAccent.copy(alpha = 0.65f)))
        }
    }
}

@Composable
private fun ChatImageAttachmentPreview(
    attachment: ChatAttachment,
    onPreview: () -> Unit,
) {
    val context = LocalContext.current
    val model: Any? = attachment.uri ?: attachment.bitmap
    Surface(
        modifier = Modifier
            .size(176.dp)
            .clip(AIRIShapes.md)
            .clickable(onClick = onPreview),

        shape = AIRIShapes.md,
        color = AiriTheme.surfaceVariant,
        border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.65f)),
        tonalElevation = 1.dp,
    ) {
        if (model != null) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(model).crossfade(true).build(),
                contentDescription = stringResource(R.string.attachment_type_image),
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            )
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Outlined.BrokenImage,
                    contentDescription = stringResource(R.string.attachment_type_image),
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
    }
}

@Composable
private fun AttachmentChip(
    attachment: com.airi.assistant.domain.ChatAttachment,
    isRemovalEnabled: Boolean = true,
    onRemove: () -> Unit,
    onPreview: () -> Unit,
) {
    // Attachment cards are neutral document/media surfaces; the accent color is
    // reserved for actions and must not make every file look like a primary CTA.
    val context = LocalContext.current
    val isImageAttachment = attachment.contentType == AttachmentPolicy.ContentType.IMAGE
    val chipWidth = if (isImageAttachment) 92.dp else 108.dp
    val chipHeight = if (isImageAttachment) 92.dp else 84.dp
    val typeLabel = when (attachment.contentType) {
        AttachmentPolicy.ContentType.IMAGE -> stringResource(R.string.attachment_type_image)
        AttachmentPolicy.ContentType.VIDEO -> stringResource(R.string.attachment_type_video)
        AttachmentPolicy.ContentType.TEXT -> stringResource(R.string.attachment_type_text)
        AttachmentPolicy.ContentType.DOCUMENT -> stringResource(R.string.attachment_type_document)
        AttachmentPolicy.ContentType.FILE -> stringResource(R.string.attachment_type_file)
    }
    val badgeLabel = attachment.safeDisplayName.substringAfterLast('.', "")
        .takeIf { it.isNotBlank() }
        ?.uppercase()
        ?.take(8)
        ?: when (attachment.contentType) {
            AttachmentPolicy.ContentType.IMAGE -> "IMG"
            AttachmentPolicy.ContentType.VIDEO -> "VIDEO"
            AttachmentPolicy.ContentType.TEXT -> "TXT"
            AttachmentPolicy.ContentType.DOCUMENT -> "DOC"
            AttachmentPolicy.ContentType.FILE -> "FILE"
        }
    Box(
        modifier = Modifier
            .size(width = chipWidth, height = chipHeight)
            .shadow(2.dp, AIRIShapes.md, ambientColor = Color.Black.copy(alpha = 0.14f), spotColor = Color.Black.copy(alpha = 0.20f))
            .clip(AIRIShapes.md)
            .background(AiriTheme.surfaceVariant.copy(alpha = 0.98f))
            .border(1.dp, AiriTheme.outline.copy(alpha = 0.65f), AIRIShapes.md)
            .clickable(onClick = onPreview)
            .semantics {
                contentDescription = "${attachment.safeDisplayName}, $typeLabel"
                role = Role.Button
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isImageAttachment) 80.dp else 56.dp)
                .padding(horizontal = if (isImageAttachment) 3.dp else 6.dp, vertical = 3.dp)
                .clip(AIRIShapes.sm)
                .background(AiriTheme.surface.copy(alpha = 0.72f)),
            contentAlignment = Alignment.Center
        ) {
            val fallback = when (attachment.contentType) {
                AttachmentPolicy.ContentType.IMAGE -> Icons.Default.Image
                AttachmentPolicy.ContentType.VIDEO -> Icons.Outlined.Videocam
                AttachmentPolicy.ContentType.TEXT -> Icons.Outlined.Description
                AttachmentPolicy.ContentType.DOCUMENT -> Icons.Outlined.Article
                AttachmentPolicy.ContentType.FILE -> Icons.Default.AttachFile
            }
            val thumbModel: Any? = attachment.uri ?: attachment.bitmap
            if (attachment.isVisualImage && thumbModel != null) {
                AsyncImage(
                    model = ImageRequest.Builder(context).data(thumbModel).crossfade(true).build(),
                    contentDescription = typeLabel,
                    modifier = Modifier.matchParentSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                )
            } else {
                Icon(fallback, contentDescription = typeLabel, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(30.dp))
            }
            if (attachment.contentType == AttachmentPolicy.ContentType.VIDEO) {
                Surface(
                    shape = CircleShape,
                    color = AiriTheme.onSurface.copy(alpha = 0.78f),
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = stringResource(R.string.workspace_preview), tint = AiriTheme.surface, modifier = Modifier.padding(7.dp))
                }
            }
        }
        Surface(
            shape = AIRIShapes.sm,
            color = AiriTheme.surface.copy(alpha = 0.96f),
            contentColor = AiriTheme.onSurfaceVariant,
            border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.70f)),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 5.dp)
        ) {
            Text(
                badgeLabel,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.25.sp,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
        if (isRemovalEnabled) {
            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(26.dp)
                    .background(AiriTheme.surface.copy(alpha = 0.92f), CircleShape),
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(R.string.remove),
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

private fun formatAttachmentBytes(bytes: Long?): String? = bytes?.takeIf { it >= 0L }?.let {
    when {
        it >= 1024L * 1024L -> "${"%.1f".format(it / (1024.0 * 1024.0))} MB"
        it >= 1024L -> "${it / 1024L} KB"
        else -> "$it B"
    }
}

@Composable
private fun AttachmentPreviewDialog(attachment: ChatAttachment, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val typeLabel = when (attachment.contentType) {
        AttachmentPolicy.ContentType.IMAGE -> stringResource(R.string.attachment_type_image)
        AttachmentPolicy.ContentType.VIDEO -> stringResource(R.string.attachment_type_video)
        AttachmentPolicy.ContentType.TEXT -> stringResource(R.string.attachment_type_text)
        AttachmentPolicy.ContentType.DOCUMENT -> stringResource(R.string.attachment_type_document)
        AttachmentPolicy.ContentType.FILE -> stringResource(R.string.attachment_type_file)
    }
    val extension = attachment.safeDisplayName.substringAfterLast('.', "")
        .takeIf { it.isNotBlank() }?.uppercase()
    val detailType = listOfNotNull(typeLabel, extension).distinct().joinToString(" • ")
    val exactSizeBytes by produceState<Long?>(attachment.sizeBytes, attachment.persistedPath) {
        value = attachment.sizeBytes ?: attachment.persistedPath?.let { path ->
            runCatching { java.io.File(path).length().takeIf { it > 0L } }.getOrNull()
        }
    }
    val thumbModel: Any? = attachment.uri ?: attachment.bitmap
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            shape = AIRIShapes.lg,
            color = AiriTheme.surface,
            tonalElevation = 8.dp
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.attachment_preview_title), color = AiriTheme.onSurface, fontWeight = FontWeight.SemiBold)
                        Text(detailType, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, stringResource(R.string.close), tint = AiriTheme.onSurface) }
                }
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp, max = 420.dp).clip(AIRIShapes.md).background(AiriTheme.background),
                    contentAlignment = Alignment.Center
                ) {
                    if (attachment.isVisualImage && thumbModel != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(context).data(thumbModel).crossfade(true).build(),
                            contentDescription = stringResource(
                                R.string.attachment_content_description,
                                attachment.safeDisplayName,
                                typeLabel,
                                "",
                            ),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.InsertDriveFile, typeLabel, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(52.dp))
                            Spacer(Modifier.height(8.dp))
                            Text(typeLabel, color = AiriTheme.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            formatAttachmentBytes(exactSizeBytes)?.let { Text(it, color = AiriTheme.onSurfaceVariant, fontSize = 11.sp) }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = AIRIShapes.md,
                    color = AiriTheme.surfaceVariant.copy(alpha = 0.58f),
                    border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                        AttachmentDetailRow(stringResource(R.string.attachment_detail_name), attachment.safeDisplayName)
                        AttachmentDetailRow(stringResource(R.string.attachment_detail_type), detailType)
                        AttachmentDetailRow(stringResource(R.string.attachment_detail_mime), attachment.normalizedMimeType.ifBlank { "*/*" })
                        AttachmentDetailRow(stringResource(R.string.attachment_detail_size), formatAttachmentBytes(exactSizeBytes) ?: stringResource(R.string.attachment_size_unknown))
                    }
                }
                if (attachment.uri != null) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, attachment.uri).apply {
                                setDataAndType(attachment.uri, attachment.normalizedMimeType.ifBlank { "*/*" })
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { context.startActivity(intent) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.OpenInNew, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.open_attachment))
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentDetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.weight(0.38f))
        Text(
            value,
            color = AiriTheme.onSurface,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = androidx.compose.ui.text.TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
            modifier = Modifier.weight(0.62f),
        )
    }
}

@Composable
private fun BlinkingCursor() {
    Text("▍", color = CosmicAccent.copy(0.85f), fontSize = 15.sp, lineHeight = 23.sp)
}

@Composable
private fun SkillDirectiveChip(
    skillName: String,
    isRemovalArmed: Boolean,
    onRemove: () -> Unit,
) {
    val selectedSkillDescription = stringResource(R.string.cd_selected_skill, skillName)
    val chipColor = if (isRemovalArmed) CosmicAccent.copy(alpha = 0.16f) else AiriTheme.onSurface.copy(alpha = 0.035f)
    val outlineColor = if (isRemovalArmed) CosmicAccent.copy(alpha = 0.75f) else AiriTheme.outline.copy(alpha = 0.55f)
    Surface(
        modifier = Modifier.semantics { contentDescription = selectedSkillDescription },
        shape = RoundedCornerShape(7.dp),
        color = chipColor,
        border = BorderStroke(if (isRemovalArmed) 1.dp else 0.75.dp, outlineColor)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = skillName,
                    color = if (isRemovalArmed) CosmicAccent else AiriTheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 132.dp)
                )
                Icon(
                    imageVector = Icons.Outlined.Extension,
                    contentDescription = null,
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(12.dp)
                )
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(20.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.cd_remove_skill, skillName),
                        tint = if (isRemovalArmed) CosmicAccent else AiriTheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

private const val SKILL_INPUT_SENTINEL = "\u2060"

// Input bar
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiriChatInputBar(
    modelState: ModelUiState,
    isGenerating: Boolean,
    isDispatchingAttachment: Boolean = false,
    isLongTextConversionInFlight: Boolean = false,
    voiceInput: String,
    voicePartial: String = "",
    voiceState: VoiceSessionState = VoiceSessionState.IDLE,
    isVadInterrupting: Boolean = false,
    smartReplies: List<SmartReply> = emptyList(),
    onSend: (String, () -> Unit) -> Unit,
    onCancel: () -> Unit = {},
    onSmartReply: (String) -> Unit = {},
    onSmartReplyEdit: (String) -> Unit = {},
    onSmartReplyDismiss: () -> Unit = {},
    onPickImage: () -> Unit = {},
    onPickVideo: () -> Unit = {},
    onPickText: () -> Unit = {},
    onPickFile: () -> Unit = {},
    onPickRecentFile: () -> Unit = {},
    onTakePhoto: () -> Unit = {},
    onMicClick: () -> Unit,
    onVoiceChatClick: () -> Unit,
    onVoiceConsumed: () -> Unit,
    onOpenModels: () -> Unit,
    onNavigate: (String) -> Unit = {},
    // : called when user converts large prompt to attached file
    onStageFile: (android.net.Uri) -> Unit = {},
    draftText: String = "",
    onDraftTextChanged: (String) -> Unit = {},
    // When non-null, pre-fills the text field
    externalInputText: String? = null,
    onExternalInputConsumed: () -> Unit = {},
    onUserStartedTyping: () -> Unit = {},

    onFocusChanged: (Boolean) -> Unit = {},
    skillSuggestions: List<ChatInputSuggestion> = emptyList(),
    knowledgeSuggestions: List<ChatInputSuggestion> = emptyList(),
    onSkillQueryChanged: (String) -> Unit = {},
    onKnowledgeQueryChanged: (String) -> Unit = {},

    attachments: List<ChatAttachment> = emptyList(),
    onRemoveAttachment: (String) -> Unit = {},
    imageInputEnabled: Boolean = true,
    onDropFiles: (List<Uri>) -> Unit = {}
    ,agentTaskLabel: String = ""
    ,agentCompletedSteps: Int = 0
    ,agentTotalSteps: Int = 0
    ,agentTaskCompleted: Boolean = false
) {
    val context          = LocalContext.current
    val focusManager      = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var showAttachPopup by remember { mutableStateOf(false) }
    var previewAttachment by remember { mutableStateOf<ChatAttachment?>(null) }
    var isDragActive by remember { mutableStateOf(false) }
    val currentDropHandler by rememberUpdatedState(onDropFiles)
    val dragTarget = remember {
        object : DragAndDropTarget {
            override fun onStarted(event: DragAndDropEvent) { isDragActive = true }
            override fun onEntered(event: DragAndDropEvent) { isDragActive = true }
            override fun onExited(event: DragAndDropEvent) { isDragActive = false }
            override fun onEnded(event: DragAndDropEvent) { isDragActive = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val clipData = event.toAndroidDragEvent().clipData ?: return false
                val uris = (0 until clipData.itemCount)
                    .mapNotNull { index -> clipData.getItemAt(index).uri }
                    .distinct()
                isDragActive = false
                if (uris.isEmpty()) return false
                currentDropHandler(uris)
                return true
            }
        }
    }
    // Keep collapsed and expanded states available; the content remains
    // scrollable so every attachment shortcut is reachable on small screens.
    val attachSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    var text by rememberSaveable { mutableStateOf(draftText) }
    var isSkillPickerOpen by rememberSaveable { mutableStateOf(false) }
    var skillRemovalStage by rememberSaveable { mutableStateOf(0) }
    var activeAttachmentMode by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(draftText) {
        if (text != draftText) {
            text = draftText
            isSkillPickerOpen = false
            skillRemovalStage = 0
        }
    }
    // The chat composer is intentionally compact; full-screen editing remains
    // available for long text without permanently consuming the chat viewport.
    var showFullScreenEditor by rememberSaveable { mutableStateOf(false) }
    val isInferenceReady = modelState.isModelReady || modelState.isCloudReady
    val isInteractionLocked = isGenerating || isDispatchingAttachment || isLongTextConversionInFlight
    val isTextEditingEnabled = isGenerating ||
        (isInferenceReady && !isDispatchingAttachment && !isLongTextConversionInFlight)
    val isTyping = text.isNotBlank()
    val hasComposerOverride = isTyping || attachments.isNotEmpty()
    val canSend = hasComposerOverride && isInferenceReady && !modelState.isModelLoading &&
        !isDispatchingAttachment && !isLongTextConversionInFlight
    val shortcutInput = text.trimStart()
    val showingSkillShortcuts = shortcutInput.startsWith("/") && !shortcutInput.startsWith("/skill:")
    val showingKnowledgeShortcuts = shortcutInput.startsWith("@")
    val activeSuggestions = when {
        isSkillPickerOpen || showingSkillShortcuts -> skillSuggestions
        showingKnowledgeShortcuts -> knowledgeSuggestions
        else -> emptyList()
    }

    fun applyAttachmentPrompt(promptRes: Int, mode: String? = null) {
        val merged = AttachmentActionPromptPolicy.merge(text, context.getString(promptRes))
        text = merged
        if (mode != null) activeAttachmentMode = mode
        onDraftTextChanged(merged)
    }

    /** Raw attachment selection must not author text on the user's behalf. */
    fun prepareRawAttachmentSelection() {
        activeAttachmentMode = ""
    }

    // Large prompt conversion is handled on send by the ViewModel. Never create a
    // file from a LaunchedEffect while the user is still typing or pasting.
    val showWarningBanner = false
    val showLimitBottomSheet = false
    var hasDismissedBottomSheet by remember(text.length < 3000) { mutableStateOf(false) }

    val limitSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Apply external pre-fill (e.g. from Edit bubble action)
    LaunchedEffect(externalInputText) {
        val prefill = externalInputText
        if (prefill != null) {
            onDraftTextChanged(prefill)
            onExternalInputConsumed()
        }
    }
    val showSend = isTyping || attachments.isNotEmpty() || isInteractionLocked
    val mainAction = ChatMainActionPolicy.resolve(
        showSend = showSend,
        isGenerating = isGenerating,
        isDispatchingAttachment = isDispatchingAttachment,
        isLongTextConversionInFlight = isLongTextConversionInFlight,
        canSend = canSend,
        inferenceReady = isInferenceReady,
        modelLoading = modelState.isModelLoading,
    )

    // A successful send should return the chat to its full-height reading state.
    // The composer remains available at the bottom; tapping it again requests
    // focus and the platform keyboard brings the input state back naturally.
    val finishAcceptedSend: () -> Unit = {
        Log.i("AIRI_SEND_TRACE", "send_callback accepted t=${SystemClock.elapsedRealtime()}")
        text = ""
        activeAttachmentMode = ""
        onDraftTextChanged("")
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    if (showFullScreenEditor) {
        Dialog(
            onDismissRequest = { showFullScreenEditor = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier.fillMaxSize().imePadding(),
                color = AiriTheme.background
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.chat_assign_task_hint),
                            color = AiriTheme.onSurfaceVariant,
                            fontSize = 14.sp
                        )
                        TextButton(onClick = { showFullScreenEditor = false }) {
                            Text(stringResource(android.R.string.ok), color = CosmicAccent)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    BasicTextField(
                        value = text,
                        onValueChange = {
                            text = it
                            onDraftTextChanged(it)
                        },
                        enabled = isTextEditingEnabled,
                        modifier = Modifier.fillMaxSize(),
                        textStyle = androidx.compose.ui.text.TextStyle(
                            color = AiriTheme.onBackground,
                            fontSize = 17.sp,
                            lineHeight = 25.sp,
                            textAlign = TextAlign.Start
                        ),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(CosmicAccent),
                        decorationBox = { inner ->
                            Box(modifier = Modifier.fillMaxSize()) {
                                if (text.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.chat_assign_task_hint),
                                        color = AiriTheme.onBackground.copy(0.35f),
                                        fontSize = 17.sp
                                    )
                                }
                                inner()
                            }
                        }
                    )
                }
            }
        }
    }

    val micPulse = 1f

    LaunchedEffect(voiceInput) {
        if (voiceInput.isNotBlank()) {
            onDraftTextChanged(
                listOf(text, voiceInput).filter { it.isNotBlank() }.joinToString(" ")
            )
            onVoiceConsumed()
        }
    }

    if (showLimitBottomSheet && !hasDismissedBottomSheet) {
        ModalBottomSheet(
            onDismissRequest = { hasDismissedBottomSheet = true },
            sheetState = limitSheetState,
            containerColor = AiriTheme.surface,
            scrimColor = Color.Black.copy(alpha = 0.32f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
                    .padding(bottom = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(
                    Icons.Outlined.WarningAmber, null,
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    stringResource(R.string.char_limit_reached_title),
                    style = AiriTheme.typography.headlineSmall,
                    color = AiriTheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    stringResource(R.string.char_limit_reached_desc),
                    style = AiriTheme.typography.bodyMedium,
                    color = AiriTheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Button(
                    onClick = {
                        val uri = ComposerTextFileStore.create(context, text)
                        if (uri != null) {
                            onStageFile(uri)
                            onDraftTextChanged("")
                            hasDismissedBottomSheet = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent),
                    shape = AIRIShapes.md
                ) {
                    Text(stringResource(R.string.auto_convert), color = Color.White)
                }
                TextButton(
                    onClick = { hasDismissedBottomSheet = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.chat_keep), color = AiriTheme.onSurfaceVariant)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()

    ) {

        // : Warning banner for 2000-3000 chars
        if (showWarningBanner) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFFFB347).copy(alpha = 0.10f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Outlined.Info, null,
                    tint     = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    stringResource(R.string.char_limit_warning),
                    fontSize = 12.sp,
                    color    = Color(0xFFFFB347),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Compact follow-up chips (see SmartReplyBar): one tap sends the full request,
        // the pencil edits it in the composer first, and the row can be dismissed.
        if (smartReplies.isNotEmpty() && !isGenerating) {
            SmartReplyBar(
                replies = smartReplies,
                onSend = { reply -> onSmartReply(reply.prompt) },
                onEdit = { reply -> onSmartReplyEdit(reply.prompt) },
                onDismiss = onSmartReplyDismiss,
            )
        }

        // Voice state banner
        if (voiceState != VoiceSessionState.IDLE) {
            val waveColor = when {
                isVadInterrupting                           -> Color(0xFFFFB347)
                voiceState == VoiceSessionState.LISTENING  -> Color(0xFFFF6B6B)
                voiceState == VoiceSessionState.PROCESSING -> CosmicAccent
                voiceState == VoiceSessionState.SPEAKING   -> Color(0xFF4FC3F7)
                else -> CosmicAccent
            }
            val label = when {
                isVadInterrupting                          -> stringResource(R.string.voice_interrupting)
                voiceState == VoiceSessionState.LISTENING  -> stringResource(R.string.voice_listening)
                voiceState == VoiceSessionState.PROCESSING -> stringResource(R.string.voice_processing)
                voiceState == VoiceSessionState.SPEAKING   -> stringResource(R.string.voice_speaking)
                else -> ""
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                VoiceWaveformBars(active = voiceState == VoiceSessionState.LISTENING || isVadInterrupting, color = waveColor)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(label, color = waveColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    if (voiceState == VoiceSessionState.LISTENING && voicePartial.isNotBlank()) {
                        Text(
                            text = voicePartial,
                            color = AiriTheme.onBackground.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // No model warning
        if (!isInferenceReady && !modelState.isModelLoading) {
            TextButton(onClick = onOpenModels, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                Icon(Icons.Outlined.Warning, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.no_model_tap_select), color = Color(0xFFFFCC00), fontSize = 12.sp)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .clip(AIRIShapes.xl)
                .background(AiriTheme.surface.copy(alpha = 0.97f))
                .border(0.5.dp, AiriTheme.outline.copy(alpha = 0.6f), AIRIShapes.xl)
        ) {
            if (activeAttachmentMode.isNotBlank()) {
                val modeTitle = when (activeAttachmentMode) {
                    "website" -> stringResource(R.string.attach_website)
                    "slides" -> stringResource(R.string.attach_slides)
                    "app" -> stringResource(R.string.attach_app)
                    "spreadsheet" -> stringResource(R.string.attach_spreadsheet)
                    "plan" -> stringResource(R.string.attach_plan)
                    "scheduled" -> stringResource(R.string.attach_scheduled_tasks)
                    "tasks" -> stringResource(R.string.attach_recent_tasks)
                    "prompt" -> stringResource(R.string.prompt_builder_shortcut)
                    "skills" -> stringResource(R.string.attach_skills)
                    "image" -> stringResource(R.string.attach_image)
                    "camera" -> stringResource(R.string.attach_camera)
                    "video" -> stringResource(R.string.attach_video)
                    "text" -> stringResource(R.string.attach_text)
                    "file" -> stringResource(R.string.attach_files)
                    "edit_image" -> stringResource(R.string.attach_edit_image)
                    "voice" -> stringResource(R.string.attach_conversation_mode)
                    else -> stringResource(R.string.attach_files)
                }
                Surface(
                    modifier = Modifier
                        .wrapContentWidth()
                        .align(Alignment.End)
                        .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
                    shape = AIRIShapes.pill,
                    color = AiriTheme.surfaceVariant.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, AiriTheme.outline.copy(alpha = 0.55f)),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = when (activeAttachmentMode) {
                                "website" -> Icons.Outlined.Language
                                "slides" -> Icons.Outlined.Slideshow
                                "app" -> Icons.Outlined.PhoneAndroid
                                "spreadsheet" -> Icons.Outlined.Storage
                                else -> Icons.Outlined.AutoAwesome
                            },
                            contentDescription = null,
                            tint = AiriTheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = modeTitle,
                            color = AiriTheme.onSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        IconButton(
                            onClick = { activeAttachmentMode = "" },
                            modifier = Modifier.size(24.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.chat_composer_action_mode_clear),
                                tint = AiriTheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
            if (agentTotalSteps > 0 && (isGenerating || agentTaskCompleted)) {
                DockedTaskPill(
                    label = agentTaskLabel,
                    completedSteps = agentCompletedSteps,
                    totalSteps = agentTotalSteps,
                    isWorking = isGenerating,
                )
            }
            if (isDragActive) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    shape = AIRIShapes.md,
                    color = CosmicAccent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, CosmicAccent.copy(alpha = 0.72f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.FileDownload, contentDescription = null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.attachment_drop_here), color = AiriTheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (isDispatchingAttachment) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(color = CosmicAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.attachment_preparing), color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                }
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    color = CosmicAccent,
                    trackColor = CosmicAccent.copy(alpha = 0.16f)
                )
            }
            if (attachments.isNotEmpty()) {
                UnifiedAttachmentCollection(
                    attachments = attachments,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    compact = true,
                    processingState = when {
                        isDispatchingAttachment -> com.airi.assistant.ui.components.AttachmentProcessingState.PREPARING
                        isLongTextConversionInFlight -> com.airi.assistant.ui.components.AttachmentProcessingState.PROCESSING
                        else -> com.airi.assistant.ui.components.AttachmentProcessingState.SELECTED
                    },
                    removable = !isDispatchingAttachment,
                    onRemove = { onRemoveAttachment(it.uid) },
                    onOpen = { previewAttachment = it },
                )
            }
            val selectedSkillIds = com.airi.assistant.ui.composer.ComposerDirectivePolicy.leadingSkillIds(text)
            if (activeSuggestions.isNotEmpty() && !isGenerating) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    shape = AIRIShapes.md,
                    color = AiriTheme.surfaceVariant,
                    border = BorderStroke(1.dp, CosmicAccent.copy(alpha = 0.18f))
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        contentPadding = PaddingValues(vertical = 4.dp)
                    ) {
                        items(
                            items = activeSuggestions,
                            key = { suggestion -> "${suggestion.isKnowledge}:${suggestion.id}" }
                        ) { suggestion ->
                        val suggestionCategory = stringResource(
                            if (suggestion.isKnowledge) R.string.input_saved_knowledge else R.string.skill_title
                        )
                        val suggestionDescription = listOf(
                            suggestionCategory,
                            suggestion.title,
                            suggestion.subtitle.takeIf { it.isNotBlank() }
                        ).filterNotNull().joinToString(", ")
                        Surface(
                            onClick = {
                                val selectedText = com.airi.assistant.ui.composer.ComposerDirectivePolicy.applySelection(
                                    currentText = text,
                                    directiveId = suggestion.id,
                                    isKnowledge = suggestion.isKnowledge,
                                )
                                text = selectedText
                                onDraftTextChanged(selectedText)
                                isSkillPickerOpen = false
                                skillRemovalStage = 0
                                onSkillQueryChanged("")
                                onKnowledgeQueryChanged("")
                            },
                            color = Color.Transparent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = true) {
                                    contentDescription = suggestionDescription
                                    role = Role.Button
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = if (suggestion.isKnowledge) Icons.Outlined.Lightbulb else Icons.Outlined.Extension,
                                    contentDescription = null,
                                    tint = AiriTheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        suggestion.title,
                                        color = AiriTheme.onSurface,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        if (suggestion.subtitle.isBlank() && suggestion.isKnowledge) {
                                            stringResource(R.string.input_saved_knowledge)
                                        } else {
                                            suggestion.subtitle
                                        },
                                        color = AiriTheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 0.dp),
                horizontalArrangement = Arrangement.End
            ) {
                val fullScreenEditorDescription = stringResource(R.string.expand)
                if (ChatUiPolicy.shouldShowExpandAction(text)) {
                    IconButton(
                        onClick = { showFullScreenEditor = true },
                        modifier = Modifier.size(48.dp).semantics {
                            contentDescription = fullScreenEditorDescription
                            role = Role.Button
                        }
                    ) {
                        Icon(
                            Icons.Outlined.Fullscreen,
                            contentDescription = null,
                            tint = AiriTheme.onBackground.copy(0.45f),
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                val composerVisibleText = com.airi.assistant.ui.composer.ComposerDirectivePolicy.taskText(text)
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (selectedSkillIds.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            contentPadding = PaddingValues(horizontal = 2.dp),
                        ) {
                            items(selectedSkillIds, key = { it }) { skillId ->
                                val selectedSkillName = skillSuggestions.firstOrNull { it.id == skillId }?.title
                                    ?: skillId.replace('_', ' ')
                            SkillDirectiveChip(
                                skillName = selectedSkillName,
                                isRemovalArmed = skillRemovalStage == 2,
                                onRemove = {
                                    val updatedText = com.airi.assistant.ui.composer.ComposerDirectivePolicy.removeSkill(text, skillId)
                                    text = updatedText
                                    onDraftTextChanged(updatedText)
                                    skillRemovalStage = 0
                                },
                            )
                            }
                        }
                    }
                BasicTextField(
                    value = if (selectedSkillIds.isNotEmpty()) "$SKILL_INPUT_SENTINEL$composerVisibleText" else composerVisibleText,
                    onValueChange = { newValue ->
                        val nextVisibleText = newValue.replace(SKILL_INPUT_SENTINEL, "")
                        val sentinelDeleted = selectedSkillIds.isNotEmpty() && !newValue.contains(SKILL_INPUT_SENTINEL)
                        if (sentinelDeleted) {
                            val retainedDirective = com.airi.assistant.ui.composer.ComposerDirectivePolicy.withTaskText(
                                text,
                                nextVisibleText,
                            )
                            when (com.airi.assistant.ui.composer.ComposerDirectivePolicy.nextSkillBackspaceAction(skillRemovalStage)) {
                                com.airi.assistant.ui.composer.ComposerDirectivePolicy.SkillBackspaceAction.OPEN_PICKER -> {
                                    text = retainedDirective
                                    onDraftTextChanged(retainedDirective)
                                    isSkillPickerOpen = true
                                    skillRemovalStage = 1
                                    onSkillQueryChanged("")
                                    onKnowledgeQueryChanged("")
                                }
                                com.airi.assistant.ui.composer.ComposerDirectivePolicy.SkillBackspaceAction.ARM_REMOVAL -> {
                                    text = retainedDirective
                                    onDraftTextChanged(retainedDirective)
                                    isSkillPickerOpen = false
                                    skillRemovalStage = 2
                                }
                                com.airi.assistant.ui.composer.ComposerDirectivePolicy.SkillBackspaceAction.REMOVE_SKILL -> {
                                    val updatedText = com.airi.assistant.ui.composer.ComposerDirectivePolicy.removeSkill(
                                        text,
                                        selectedSkillIds.last(),
                                    )
                                    text = updatedText
                                    onDraftTextChanged(updatedText)
                                    isSkillPickerOpen = false
                                    skillRemovalStage = 0
                                    onSkillQueryChanged("")
                                    onKnowledgeQueryChanged("")
                                }
                            }
                        } else {
                            if (composerVisibleText.isEmpty() && nextVisibleText.isNotEmpty()) onUserStartedTyping()
                            val updatedText = com.airi.assistant.ui.composer.ComposerDirectivePolicy.withTaskText(
                                text,
                                nextVisibleText,
                            )
                            text = updatedText
                            onDraftTextChanged(updatedText)
                            isSkillPickerOpen = false
                            skillRemovalStage = 0
                            val query = nextVisibleText.trimStart()
                            if (selectedSkillIds.isNotEmpty()) {
                                if (query.startsWith("/")) {
                                    isSkillPickerOpen = true
                                    onSkillQueryChanged(query.drop(1).takeWhile { !it.isWhitespace() })
                                } else {
                                    onSkillQueryChanged("")
                                    onKnowledgeQueryChanged("")
                                }
                            } else {
                                when {
                                    query.startsWith("/skill:") || query.startsWith("@knowledge:") -> {
                                        onSkillQueryChanged("")
                                        onKnowledgeQueryChanged("")
                                    }
                                    query.startsWith("/") -> {
                                        onSkillQueryChanged(query.drop(1).takeWhile { !it.isWhitespace() })
                                    }
                                    query.startsWith("@") -> {
                                        onKnowledgeQueryChanged(query.drop(1).takeWhile { !it.isWhitespace() })
                                    }
                                    else -> {
                                        onSkillQueryChanged("")
                                        onKnowledgeQueryChanged("")
                                    }
                                }
                            }
                        }
                    },
                    enabled = isTextEditingEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 26.dp, max = 190.dp)
                        .onFocusChanged { state ->
                            // Propagate focus change upward so toolbar collapses
                            onFocusChanged(state.isFocused)
                        },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = AiriTheme.onBackground, fontSize = 15.sp,
                        textAlign = TextAlign.Start
                    ),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(CosmicAccent),
                    minLines = 1,
                    maxLines = 8,
                    decorationBox = { inner ->
                        Box {
                            if (composerVisibleText.isEmpty() && selectedSkillIds.isEmpty() && !isGenerating) {
                                Text(
                                    text = when {
                                        isDispatchingAttachment   -> stringResource(R.string.attachment_preparing)
                                        modelState.isModelLoading -> stringResource(R.string.model_is_loading)
                                        else                      -> stringResource(R.string.chat_assign_task_hint)
                                    },
                                    color = AiriTheme.onSurfaceVariant.copy(0.82f),
                                    fontSize = 15.sp,
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = TextAlign.Start
                                )
                            }
                            inner()
                        }
                    }
                )
                }
            }
            val attachmentDescription = stringResource(R.string.attach)
            val voiceInputDescription = stringResource(R.string.voice_input)
            val connectorsDescription = stringResource(R.string.connectors_title)
            val composerUtilitiesDescription = stringResource(R.string.cd_composer_utilities)
            val composerActionsDescription = stringResource(R.string.cd_composer_actions)
            val mainActionDescription = stringResource(
                when (mainAction) {
                    ChatMainAction.SEND -> R.string.send
                    ChatMainAction.CANCEL -> R.string.cancel
                    ChatMainAction.VOICE -> R.string.voice_input
                    ChatMainAction.NONE -> if (isDispatchingAttachment || isLongTextConversionInFlight) {
                        R.string.send
                    } else {
                        R.string.voice_input
                    }
                }
            )
            val mainScale = if (mainAction != ChatMainAction.NONE || isDispatchingAttachment) 1f else 0.95f
            CompositionLocalProvider(LocalLayoutDirection provides LocalLayoutDirection.current) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 6.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Keep the two action pairs anchored to opposite edges. The pair
                // containing connectors and send/live stays on the reading side,
                // while attachment and microphone stay on the opposite side.
                // The pair order mirrors with the app language, without changing
                // the action semantics or any runtime/security configuration.
                val utilities: @Composable () -> Unit = {
                    Row(
                        modifier = Modifier.semantics { contentDescription = composerUtilitiesDescription },
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .shadow(4.dp, CircleShape, ambientColor = CosmicAccent.copy(alpha = 0.28f), spotColor = CosmicAccent.copy(alpha = 0.24f))
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(CosmicAccent.copy(alpha = 0.24f), AiriTheme.surface)))
                                .border(1.dp, CosmicAccent.copy(alpha = 0.42f), CircleShape)
                                .semantics {
                                    contentDescription = attachmentDescription
                                    role = Role.Button
                                }
                                .clickable(enabled = !isDispatchingAttachment && !isLongTextConversionInFlight) { showAttachPopup = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Add,
                                attachmentDescription,
                                tint = AiriTheme.onBackground.copy(if (!isDispatchingAttachment && !isLongTextConversionInFlight) 0.7f else 0.3f),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        if (!isGenerating) {
                            Box(
                                modifier = Modifier.size(44.dp).clip(CircleShape)
                                    .semantics {
                                        contentDescription = voiceInputDescription
                                        role = Role.Button
                                    }
                                    .clickable(enabled = isInferenceReady) { onMicClick() },
                                contentAlignment = Alignment.Center
                            ) {
                                if (voiceState != VoiceSessionState.IDLE) {
                                    Box(modifier = Modifier.size((28 * micPulse).dp).clip(CircleShape).background(CosmicAccent.copy(0.18f)))
                                }
                                Icon(Icons.Outlined.Mic, voiceInputDescription,
                                    tint = AiriTheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
                val actions: @Composable () -> Unit = {
                    Row(
                        modifier = Modifier.semantics { contentDescription = composerActionsDescription },
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isGenerating) {
                            Box(
                                modifier = Modifier
                                    .clip(AIRIShapes.xl)
                                    .background(AiriTheme.surfaceVariant)
                                    .border(1.dp, AiriTheme.outline, AIRIShapes.xl)
                                    .semantics {
                                        contentDescription = connectorsDescription
                                        role = Role.Button
                                    }
                                    .clickable { onNavigate(AiriRoute.CONNECTORS) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Icon(Icons.Outlined.Hub, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = AiriTheme.onBackground.copy(0.45f), modifier = Modifier.size(12.dp))
                                }
                            }
                        }
                            Box(
                                modifier = Modifier.size(44.dp).graphicsLayer { scaleX = mainScale; scaleY = mainScale }
                                .shadow(if (isInferenceReady) 12.dp else 0.dp, CircleShape, ambientColor = CosmicAccent.copy(0.5f), spotColor = CosmicAccent.copy(0.6f))
                                .clip(CircleShape)
                                .background(when {
                                    isGenerating -> CosmicAccent
                                    isDispatchingAttachment -> CosmicAccent
                                    isInferenceReady || showSend -> CosmicAccent
                                    else -> CosmicAccent.copy(0.30f)
                                })
                                .semantics { contentDescription = mainActionDescription; role = Role.Button }
                                .clickable(enabled = mainAction != ChatMainAction.NONE) {
                                    when (mainAction) {
                                        ChatMainAction.CANCEL -> onCancel()
                                        ChatMainAction.SEND -> {
                                            Log.i("AIRI_SEND_TRACE", "send_click t=${SystemClock.elapsedRealtime()}")
                                            // Hide the IME before dispatching the
                                            // request so chat gets the full viewport.
                                            focusManager.clearFocus(force = true)
                                            keyboardController?.hide()
                                            Log.i("AIRI_SEND_TRACE", "ime_hide_requested t=${SystemClock.elapsedRealtime()}")
                                            onSend(text, finishAcceptedSend)
                                        }
                                        ChatMainAction.VOICE -> onVoiceChatClick()
                                        ChatMainAction.NONE -> Unit
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            when {
                                isDispatchingAttachment || isLongTextConversionInFlight -> CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = AiriTheme.onBackground,
                                    strokeWidth = 2.dp,
                                )
                                mainAction == ChatMainAction.SEND -> Icon(
                                    Icons.Default.ArrowUpward,
                                    mainActionDescription,
                                    tint = AiriTheme.onBackground,
                                    modifier = Modifier.size(20.dp),
                                )
                                mainAction == ChatMainAction.CANCEL -> Icon(
                                    Icons.Default.Stop,
                                    mainActionDescription,
                                    tint = AiriTheme.onBackground,
                                    modifier = Modifier.size(20.dp),
                                )
                                else -> Icon(
                                    Icons.Default.GraphicEq,
                                    mainActionDescription,
                                    tint = AiriTheme.onBackground,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
                utilities()
                actions()
            }
            }
        }

    }
    previewAttachment?.let { attachment ->
        AttachmentPreviewDialog(
            attachment = attachment,
            onDismiss = { previewAttachment = null }
        )
    }
    if (showAttachPopup) {
        ModalBottomSheet(
            onDismissRequest = { showAttachPopup = false },
            sheetState = attachSheetState,
            containerColor = Color(0xFF2B2B2B),
            contentColor = AiriTheme.onSurface,
            tonalElevation = 8.dp,
            scrimColor = Color.Black.copy(alpha = if (AiriTheme.onBackground == Color.White) 0.62f else 0.28f),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            dragHandle = {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 32.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(AiriTheme.onBackground.copy(0.25f))
                    )
                }
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.92f)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                Text(
                    text = stringResource(R.string.attach_section_media),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AttachCard(
                        icon = Icons.Outlined.Image,
                        label = if (imageInputEnabled) stringResource(R.string.attach_image) else stringResource(R.string.attachment_capability_unavailable),
                        enabled = imageInputEnabled,
                        modifier = Modifier.weight(1f)
                    ) { showAttachPopup = false; prepareRawAttachmentSelection(); onPickImage() }
                    AttachCard(
                        icon = Icons.Outlined.CameraAlt,
                        label = stringResource(R.string.attach_camera),
                        enabled = imageInputEnabled,
                        modifier = Modifier.weight(1f)
                    ) { showAttachPopup = false; prepareRawAttachmentSelection(); onTakePhoto() }
                    AttachCard(
                        icon = Icons.Outlined.Videocam,
                        label = stringResource(R.string.attach_video),
                        modifier = Modifier.weight(1f)
                    ) { showAttachPopup = false; prepareRawAttachmentSelection(); onPickVideo() }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AttachCard(
                        icon = Icons.Outlined.AttachFile,
                        label = stringResource(R.string.attach_files),
                        modifier = Modifier.weight(1f)
                    ) { showAttachPopup = false; prepareRawAttachmentSelection(); onPickFile() }
                    Spacer(modifier = Modifier.weight(1f))
                    Spacer(modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.attach_section_actions),
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
                AttachListRow(
                    Icons.Outlined.Description,
                    stringResource(R.string.attach_recent_files),
                    stringResource(R.string.attach_recent_files_desc)
                ) {
                    showAttachPopup = false
                    prepareRawAttachmentSelection()
                    onPickRecentFile()
                }
                AttachListRow(
                    Icons.Outlined.EventNote,
                    stringResource(R.string.attach_recent_tasks),
                    stringResource(R.string.attach_recent_tasks_desc)
                ) {
                    showAttachPopup = false
                    applyAttachmentPrompt(R.string.attach_recent_tasks_prompt, "tasks")
                    onNavigate(AiriRoute.AGENT_TASKS)
                }
                AttachListRow(
                    Icons.Outlined.StarBorder,
                    stringResource(R.string.attach_skills),
                    stringResource(R.string.attach_skills_desc)
                ) {
                    showAttachPopup = false
                    applyAttachmentPrompt(R.string.attach_skills_prompt, "skills")
                    onNavigate(AiriRoute.SKILL_MANAGER)
                }
                AttachListRow(
                    Icons.Outlined.EditNote,
                    stringResource(R.string.prompt_builder_shortcut),
                    stringResource(R.string.attach_prompt_builder_desc)
                ) {
                    showAttachPopup = false
                    applyAttachmentPrompt(R.string.attach_prompt_builder_prompt, "prompt")
                    onNavigate(AiriRoute.PROMPT_BUILDER)
                }
                AttachListRow(
                    Icons.Outlined.Assignment,
                    stringResource(R.string.attach_plan),
                    stringResource(R.string.attach_plan_desc)
                ) {
                    showAttachPopup = false
                    applyAttachmentPrompt(R.string.attach_plan_prompt, "plan")
                    onNavigate(AiriRoute.PLANNING_DASHBOARD)
                }
                AttachListRow(
                    Icons.Outlined.Slideshow,
                    stringResource(R.string.attach_slides),
                    stringResource(R.string.attach_slides_desc)
                ) { showAttachPopup = false; applyAttachmentPrompt(R.string.attach_slides_prompt, "slides") }
                AttachListRow(
                    Icons.Outlined.Language,
                    stringResource(R.string.attach_website),
                    stringResource(R.string.attach_website_desc)
                ) { showAttachPopup = false; applyAttachmentPrompt(R.string.attach_website_prompt, "website") }
                AttachListRow(
                    Icons.Outlined.PhoneAndroid,
                    stringResource(R.string.attach_app),
                    stringResource(R.string.attach_app_desc)
                ) { showAttachPopup = false; applyAttachmentPrompt(R.string.attach_app_prompt, "app") }
                AttachListRow(
                    icon = Icons.Outlined.Storage,
                    label = stringResource(R.string.attach_spreadsheet),
                    description = stringResource(R.string.attach_spreadsheet_desc)
                ) {
                    showAttachPopup = false
                    applyAttachmentPrompt(R.string.attach_spreadsheet_prompt, "spreadsheet")
                }
                AttachListRow(
                    icon = Icons.Outlined.History,
                    label = stringResource(R.string.attach_scheduled_tasks),
                    description = stringResource(R.string.attach_scheduled_tasks_desc)
                ) {
                    showAttachPopup = false
                    applyAttachmentPrompt(R.string.attach_scheduled_tasks_prompt, "scheduled")
                    onNavigate(AiriRoute.AGENT_TASKS)
                }
                AttachListRow(
                    icon = Icons.Outlined.Mic,
                    label = stringResource(R.string.attach_conversation_mode),
                    description = stringResource(R.string.attach_conversation_mode_desc)
                ) {
                    showAttachPopup = false
                    activeAttachmentMode = "voice"
                    onVoiceChatClick()
                }
                AttachListRow(
                    icon = Icons.Outlined.Edit,
                    label = stringResource(R.string.attach_edit_image)
                ) {
                    showAttachPopup = false
                    // Selecting an image-edit workflow must not invent the
                    // edit instruction; the user may send the image alone or
                    // write the exact change they want.
                    activeAttachmentMode = "edit_image"
                    onPickImage()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WakeActionSheet(
    onDismiss: () -> Unit,
    onChat: () -> Unit,
    onShareScreen: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = AiriTheme.surface,
        contentColor = AiriTheme.onSurface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.wake_sheet_greeting),
                style = MaterialTheme.typography.headlineSmall,
                color = AiriTheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.End
            )
            Text(
                text = stringResource(R.string.wake_sheet_prompt),
                color = AiriTheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.End
            )
            Button(
                onClick = onChat,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent, contentColor = AiriTheme.background)
            ) {
                Icon(Icons.Outlined.Mic, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.wake_sheet_chat))
            }
            OutlinedButton(onClick = onShareScreen, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.ScreenShare, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.wake_sheet_share_screen))
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun AttachCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(AIRIShapes.md)
            .background(AiriTheme.surfaceVariant)
            .border(1.dp, AiriTheme.outline.copy(alpha = 0.9f), AIRIShapes.md)
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, contentDescription = label, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(26.dp))
        Text(
            text = label,
            color = if (enabled) AiriTheme.onSurface else AiriTheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1
        )
    }
}

@Composable
private fun AttachListRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    description: String = "",
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                color = AiriTheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            if (description.isNotBlank()) {
                Text(
                    text = description,
                    color = AiriTheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ModelErrorDialog(error: String, errorType: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AiriTheme.surface,
        titleContentColor = AiriTheme.onSurface, textContentColor = AiriTheme.onSurface,
        shape = AIRIShapes.xl,
        title = { Text(stringResource(R.string.model_error), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(error)
                Text(errorType, color = AiriTheme.onBackground.copy(0.45f), fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(onClick = onDismiss, colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent, contentColor = AiriTheme.onBackground)) {
                Text(stringResource(R.string.ok))
            }
        }
    )
}

@Composable
fun AiriDrawer(
    modelState: ModelUiState,
    onNavigate: (String) -> Unit,
    onNewChat: () -> Unit,
    onLogout: () -> Unit
) {

    val user    = remember { ServiceLocator.authService.currentUser() }
    val email   = user?.email ?: "guest@airi.ai"
    val initial = email.firstOrNull()?.uppercaseChar()?.toString() ?: "A"

    ModalDrawerSheet(
        drawerContainerColor = AiriTheme.surface,
        drawerContentColor   = AiriTheme.onSurface,
        modifier = Modifier
            .width(300.dp)
            .clip(RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp))
    ) {
        Box(modifier = Modifier.fillMaxHeight()) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 112.dp).verticalScroll(rememberScrollState())) {
                Box(modifier = Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(CosmicAccent.copy(0.15f), Color.Transparent)))
                    .clickable { onNavigate(AiriRoute.PROFILE) }.padding(20.dp)) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier.size(44.dp).clip(CircleShape).background(CosmicAccent.copy(0.2f)).border(1.5.dp, CosmicAccent.copy(0.5f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) { Text(initial, color = CosmicAccent, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(stringResource(R.string.app_agent_title), fontWeight = FontWeight.Bold, color = AiriTheme.onBackground, fontSize = 15.sp)
                                Text(email, color = AiriTheme.onBackground.copy(0.5f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Divider(color = AiriTheme.onBackground.copy(0.06f))
                Spacer(Modifier.height(8.dp))
                DrawerActionItem(icon = Icons.Outlined.AddComment, label = stringResource(R.string.new_chat), onClick = onNewChat)
                DrawerNavItem(icon = Icons.Outlined.Forum, label = stringResource(R.string.chats), route = AiriRoute.HISTORY, onNavigate = onNavigate)
                DrawerNavItem(icon = Icons.Outlined.Psychology, label = stringResource(R.string.memory), route = AiriRoute.MEMORY, onNavigate = onNavigate)
                DrawerNavItem(icon = Icons.Outlined.Extension, label = stringResource(R.string.integrations), route = AiriRoute.INTEGRATIONS, onNavigate = onNavigate)
                DrawerNavItem(icon = Icons.Outlined.BuildCircle, label = stringResource(R.string.custom_skills), route = AiriRoute.SKILL_MANAGER, onNavigate = onNavigate)
                DrawerNavItem(icon = Icons.Outlined.Share, label = stringResource(R.string.invite_friends), route = AiriRoute.REFERRALS, onNavigate = onNavigate)
                Spacer(Modifier.height(4.dp))
                Divider(color = AiriTheme.onBackground.copy(0.06f))
                Spacer(Modifier.height(4.dp))
                DrawerNavItem(icon = Icons.Outlined.ManageHistory, label = stringResource(R.string.agent_logs), route = AiriRoute.AGENT_LOGS, onNavigate = onNavigate)
                DrawerNavItem(icon = Icons.Outlined.Tune, label = stringResource(R.string.agent_control), route = AiriRoute.AGENT_CONTROL, onNavigate = onNavigate)
            }
            Box(
                modifier = Modifier.fillMaxWidth().height(32.dp).align(Alignment.BottomCenter).offset(y = (-112).dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, AiriTheme.surface)))
            )
            Column(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(AiriTheme.surface)) {
                Divider(color = AiriTheme.onBackground.copy(0.08f))
                DrawerNavItem(icon = Icons.Outlined.Settings, label = stringResource(R.string.settings), route = AiriRoute.SETTINGS, onNavigate = onNavigate)
                DrawerActionItem(icon = Icons.Outlined.Logout, label = stringResource(R.string.sign_out), tint = Color(0xFFFF6B6B), onClick = onLogout)
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

private fun shareAiResponse(context: android.content.Context, response: String) {
    val shareText = response.trim()
    if (shareText.isBlank()) return
    AnalyticsService.shareableOutputShared("android_share")
    ContentPlatformActions.launchShare(context, shareText, context.getString(R.string.share_chat))
}

private fun shareChatTranscript(context: android.content.Context, messages: List<ChatMessage>) {
    val transcript = messages
        .takeLast(100)
        .joinToString(separator = "\n\n") { message ->
            val speaker = if (message.isUser) "You" else "AIRI"
            "$speaker:\n${message.text.trim()}"
        }
        .take(250_000)
        .trim()
    if (transcript.isBlank()) return
    AnalyticsService.shareableOutputShared("android_chat_share")
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, transcript)
    }
    context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_chat)))
}

@Composable
private fun DrawerNavItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, route: String, onNavigate: (String) -> Unit) {
    NavigationDrawerItem(
        icon = { Icon(icon, null, tint = AiriTheme.onBackground.copy(0.7f)) },
        label = { Text(label, color = AiriTheme.onBackground) },
        selected = false,
        onClick = { onNavigate(route) },
        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
private fun DrawerActionItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color = AiriTheme.onBackground.copy(0.7f), onClick: () -> Unit) {
    NavigationDrawerItem(
        icon = { Icon(icon, null, tint = AiriTheme.onSurfaceVariant) },
        label = { Text(label, color = tint) },
        selected = false, onClick = onClick,
        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
private fun GenerationSettingsDialog(viewModel: ChatViewModel, onDismiss: () -> Unit) {
    val temperature  by viewModel.temperature.collectAsStateWithLifecycle()
    val maxTokens    by viewModel.maxTokens.collectAsStateWithLifecycle()
    val systemPrompt by viewModel.systemPrompt.collectAsStateWithLifecycle()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AiriTheme.surface, titleContentColor = AiriTheme.onSurface, textContentColor = AiriTheme.onSurface,
        shape = AIRIShapes.xl,
        title = { Text(stringResource(R.string.generation_settings), fontWeight = FontWeight.Bold) },
        text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(stringResource(R.string.generation_settings_description), color = AiriTheme.onBackground.copy(0.5f), fontSize = 12.sp)
                    Column {
                        val temperatureLabel = "%.1f".format(temperature)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(stringResource(R.string.temperature), fontSize = 13.sp)
                            Text(temperatureLabel, color = CosmicAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        Slider(value = temperature, onValueChange = { viewModel.setTemperature(it) }, valueRange = 0.1f..1.0f,
                            colors = SliderDefaults.colors(thumbColor = CosmicAccent, activeTrackColor = CosmicAccent))
                        Text(stringResource(R.string.temperature_hint), color = AiriTheme.onBackground.copy(0.35f), fontSize = 11.sp)
                    }
                Column {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.max_tokens), fontSize = 13.sp)
                        Text("$maxTokens", color = CosmicAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Slider(value = maxTokens.toFloat(), onValueChange = { viewModel.setMaxTokens(it.toInt()) }, valueRange = 64f..2048f, steps = 15,
                        colors = SliderDefaults.colors(thumbColor = CosmicAccent, activeTrackColor = CosmicAccent))
                }
                Column {
                    Text(stringResource(R.string.system_prompt_override), fontSize = 13.sp)
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = systemPrompt, onValueChange = { viewModel.setSystemPrompt(it) },
                        placeholder = { Text(stringResource(R.string.leave_empty_default), color = AiriTheme.onBackground.copy(0.3f), fontSize = 12.sp) },
                        minLines = 2, maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = CosmicAccent, unfocusedBorderColor = AiriTheme.outline, focusedTextColor = AiriTheme.onSurface, unfocusedTextColor = AiriTheme.onBackground)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss, colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent, contentColor = AiriTheme.onBackground)) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = AiriTheme.onBackground.copy(0.6f)) } }
    )
}

@Composable
private fun VoiceWaveformBars(active: Boolean, color: Color, barCount: Int = 5, modifier: Modifier = Modifier) {
    val barAlpha = if (active) 0.88f else 0.40f
    Row(modifier = modifier.height(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in 0 until barCount) {
            val maxH = when (i % 3) { 0 -> 14f; 1 -> 18f; else -> 10f }
            val barHeight = if (active) maxH else 4f
            Box(modifier = Modifier.width(3.dp).height(barHeight.dp).clip(RoundedCornerShape(2.dp)).graphicsLayer { alpha = barAlpha }.background(color))
        }
    }
}

@Composable
private fun ScrollToBottomFab(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scrollToBottomDescription = stringResource(R.string.cd_scroll_to_bottom)
    if (visible) {
        Box(
            modifier = modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(AiriTheme.surfaceVariant)
                .border(1.dp, AiriTheme.outline, CircleShape)
                .shadow(4.dp, CircleShape, ambientColor = AiriTheme.outline, spotColor = AiriTheme.outline)
                .semantics {
                    contentDescription = scrollToBottomDescription
                    role = Role.Button
                }
                .clickable { onClick() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.KeyboardArrowDown, null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

private fun android.content.Context.userFacingVoiceError(error: String): String {
    val platformCode = error.removePrefix("stt_platform_error_").toIntOrNull()
    val resourceId = when {
        error == "stt_unavailable" -> R.string.voice_error_unavailable
        error == "vosk_model_load_failed" -> R.string.voice_error_model_load
        error == "stt_empty_result" -> R.string.voice_error_empty_result
        platformCode in setOf(
            android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            android.speech.SpeechRecognizer.ERROR_NETWORK,
            android.speech.SpeechRecognizer.ERROR_SERVER
        ) -> R.string.voice_error_network
        platformCode in setOf(
            android.speech.SpeechRecognizer.ERROR_AUDIO,
            android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
        ) -> R.string.voice_error_microphone
        platformCode == android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> R.string.voice_error_busy
        platformCode in setOf(
            android.speech.SpeechRecognizer.ERROR_NO_MATCH,
            android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        ) -> R.string.voice_error_empty_result
        else -> R.string.voice_error_generic
    }
    return getString(resourceId)
}
