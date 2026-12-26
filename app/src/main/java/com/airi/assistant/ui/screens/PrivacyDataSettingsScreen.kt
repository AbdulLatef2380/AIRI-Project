package com.airi.assistant.ui.screens

import com.airi.assistant.domain.release.ReleaseScopePolicy
import com.airi.assistant.ui.components.rememberConfirmAction
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import com.airi.assistant.ui.theme.*

import com.airi.assistant.ui.theme.AiriTheme
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.airi.assistant.R
import com.airi.assistant.ui.AiriRoute
import com.airi.assistant.ui.viewmodel.ChatViewModel
import com.airi.assistant.util.ChatExporter
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.auth.identity.BiometricGatekeeper
import com.airi.assistant.domain.auth.DataDeletionCoordinator
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyDataSettingsScreen(
    viewModel:  ChatViewModel,
    onBack:     () -> Unit,
    onNavigate: (String) -> Unit,
    onLogout:   () -> Unit
) {
    val askConfirm = rememberConfirmAction()
    val context      = LocalContext.current
    val messages     by viewModel.messages.collectAsState()
    val scope        = rememberCoroutineScope()
    val snackbarHost = remember { SnackbarHostState() }
    // Route deletion through DataDeletionCoordinator — never call AuthService
    // directly from UI. The coordinator orchestrates all 8 deletion steps
    // (WorkManager, Firebase, Room, disk, credentials, preferences, cache,
    // sign-out) and surfaces structured results so the UI can respond correctly
    // to each outcome without embedding any deletion business logic here.
    val coordinator = remember { ServiceLocator.dataDeletionCoordinator }
    val profileRepository = remember { ServiceLocator.userProfileRepository }
    val profile by profileRepository.profile.collectAsState()
    val telemetryStore = remember { ServiceLocator.telemetryConsentStore }
    val telemetryConsent by telemetryStore.consentState.collectAsState()

    var showDeleteDialog by remember { mutableStateOf(false) }
    var showEraseLocalDataDialog by remember { mutableStateOf(false) }
    var deleteAcknowledged by remember { mutableStateOf(false) }
    var deleteInProgress by remember { mutableStateOf(false) }
    var deleteFailureMessage by remember { mutableStateOf<String?>(null) }
    val deletionProgress by coordinator.progress.collectAsState()

    val exportChatLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        scope.launch {
            val success = uri != null && ChatExporter.exportToUri(context, uri, messages, "application/json")
            snackbarHost.showSnackbar(
                if (success) context.getString(R.string.export_success)
                else         context.getString(R.string.export_failed)
            )
        }
    }
    val exportFullLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        viewModel.exportAllSessionsJson(uri) { success ->
            scope.launch {
                snackbarHost.showSnackbar(
                    if (success) context.getString(R.string.export_success)
                    else context.getString(R.string.export_failed)
                )
            }
        }
    }

    val importChatLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        viewModel.importChatJson(uri) { count ->
            scope.launch {
                snackbarHost.showSnackbar(
                    if (count > 0) context.getString(R.string.import_success, count)
                    else           context.getString(R.string.import_failed)
                )
            }
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost   = { SnackbarHost(snackbarHost) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AiriTheme.background.copy(alpha = 0.65f)
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back), tint = AiriTheme.onBackground)
                    }
                },
                title = {
                    Text(stringResource(R.string.privacy_data_title), fontWeight = FontWeight.Bold, color = AiriTheme.onBackground)
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsSurface {
                SettingsCategoryHeader(
                    icon  = Icons.Outlined.Security,
                    title = stringResource(R.string.data_controls)
                )
                Spacer(Modifier.height(8.dp))
                SettingsActionRow(
                    label    = stringResource(R.string.export_chats),
                    sublabel = stringResource(R.string.download_chat_history)
                ) { exportChatLauncher.launch(ChatExporter.buildFileName("json")) }
                Divider(
                    color    = AiriTheme.onBackground.copy(alpha = 0.06f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                SettingsActionRow(
                    label    = stringResource(R.string.export_all_data),
                    sublabel = stringResource(R.string.privacy_export_desc)
                ) { exportFullLauncher.launch("airi_full_export_${System.currentTimeMillis()}.json") }
                Divider(
                    color    = AiriTheme.onBackground.copy(alpha = 0.06f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                SettingsActionRow(
                    label    = stringResource(R.string.import_chats),
                    sublabel = stringResource(R.string.import_chat_history)
                ) { importChatLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                Divider(
                    color    = AiriTheme.onBackground.copy(alpha = 0.06f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                SettingsActionRow(
                    label    = stringResource(R.string.clear_chat_history),
                    sublabel = stringResource(R.string.remove_from_display)
                ) {
                    askConfirm(R.string.confirm_clear_chat_title, R.string.confirm_clear_chat_body) {
                        scope.launch {
                            viewModel.clearCurrentSessionForPrivacy().onFailure {
                                snackbarHost.showSnackbar(
                                    message = context.getString(R.string.delete_account_error_generic),
                                    actionLabel = context.getString(R.string.ok),
                                    duration = SnackbarDuration.Long
                                )
                            }
                        }
                    }
                }
                Divider(
                    color    = AiriTheme.onBackground.copy(alpha = 0.06f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                SettingsActionRow(
                    label = stringResource(R.string.attachment_cloud_consent_reset),
                    sublabel = stringResource(R.string.attachment_cloud_consent_reset_summary),
                ) {
                    viewModel.clearAllCloudAttachmentConsent()
                    scope.launch {
                        snackbarHost.showSnackbar(
                            context.getString(R.string.attachment_cloud_consent_reset_done)
                        )
                    }
                }
                Divider(
                    color    = AiriTheme.onBackground.copy(alpha = 0.06f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Sync,
                        contentDescription = null,
                        tint = AiriTheme.onSurfaceVariant
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.task_continuity_sync_title),
                            color = AiriTheme.onSurface,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = stringResource(
                                if (profile.cloudSyncEnabled) {
                                    R.string.task_continuity_sync_summary
                                } else {
                                    R.string.task_continuity_sync_requires_cloud
                                }
                            ),
                            color = AiriTheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = profile.taskContinuitySyncEnabled,
                        enabled = profile.cloudSyncEnabled,
                        onCheckedChange = { enabled ->
                            profileRepository.update { copy(taskContinuitySyncEnabled = enabled) }
                        }
                    )
                }
                Divider(
                    color    = AiriTheme.onBackground.copy(alpha = 0.06f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                SettingsActionRow(
                    label       = stringResource(R.string.delete_step_details),
                    sublabel    = stringResource(R.string.delete_step_details_sublabel),
                    destructive = true
                ) {
                    askConfirm(R.string.confirm_step_details_title, R.string.confirm_step_details_body) { scope.launch {
                        val deleted = withContext(Dispatchers.IO) {
                            runCatching { com.airi.assistant.computer.capture.ScreenCaptureService.stepFrames.clear(); com.airi.assistant.core.LiveStepStore.clear() }.isSuccess
                        }
                        snackbarHost.showSnackbar(
                            context.getString(
                                if (deleted) R.string.delete_step_details_done
                                else R.string.delete_account_error_generic
                            )
                        )
                    } }
                }
                SettingsActionRow(
                    label       = stringResource(R.string.erase_local_data),
                    sublabel    = stringResource(R.string.erase_local_data_sublabel),
                    destructive = true
                ) { showEraseLocalDataDialog = true }
                Divider(
                    color    = AiriTheme.onBackground.copy(alpha = 0.06f),
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                SettingsActionRow(
                    label       = stringResource(R.string.delete_account),
                    sublabel    = stringResource(R.string.delete_account_sublabel),
                    destructive = true
                ) {
                    deleteAcknowledged = false
                    showDeleteDialog = true
                }
            }

            SettingsSurface {
                SettingsCategoryHeader(
                    icon = Icons.Outlined.Analytics,
                    title = stringResource(R.string.telemetry_controls)
                )
                Text(
                    text = stringResource(R.string.telemetry_controls_summary),
                    color = AiriTheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                )
                ConsentToggleRow(
                    label = stringResource(R.string.analytics_consent),
                    summary = stringResource(R.string.analytics_consent_summary),
                    checked = telemetryConsent.analyticsEnabled,
                    onCheckedChange = telemetryStore::setAnalyticsEnabled
                )
                ConsentToggleRow(
                    label = stringResource(R.string.crash_consent),
                    summary = stringResource(R.string.crash_consent_summary),
                    checked = telemetryConsent.crashReportingEnabled,
                    onCheckedChange = telemetryStore::setCrashReportingEnabled
                )
                ConsentToggleRow(
                    label = stringResource(R.string.agent_telemetry_consent),
                    summary = stringResource(R.string.agent_telemetry_consent_summary),
                    checked = telemetryConsent.agentTelemetryEnabled,
                    onCheckedChange = telemetryStore::setAgentTelemetryEnabled
                )
            }

            // The dashboard is a development surface; release builds would only open
            // the "unavailable" placeholder, so the entry is not offered there.
            if (ReleaseScopePolicy.internalSurfacesEnabled) {
                ObservabilitySection(onNavigate = onNavigate)
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    if (showEraseLocalDataDialog) {
        AlertDialog(
            onDismissRequest  = { showEraseLocalDataDialog = false },
            containerColor    = AiriCard,
            titleContentColor = AiriTheme.onSurface,
            textContentColor  = AiriTheme.onSurface.copy(alpha = 0.7f),
            shape             = AIRIShapes.xl,
            title = { Text(stringResource(R.string.erase_local_data), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.erase_local_data_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        showEraseLocalDataDialog = false
                        scope.launch {
                            when (coordinator.eraseLocalData()) {
                                is DataDeletionCoordinator.DeletionResult.Success,
                                is DataDeletionCoordinator.DeletionResult.PartialSuccess -> onLogout()
                                is DataDeletionCoordinator.DeletionResult.RemoteDataDeletionUnavailable,
                                is DataDeletionCoordinator.DeletionResult.RemoteDataDeletionFailed,
                                is DataDeletionCoordinator.DeletionResult.FirebaseAuthFailed -> {
                                    snackbarHost.showSnackbar(
                                        message = context.getString(R.string.delete_account_error_generic),
                                        actionLabel = context.getString(R.string.ok),
                                        duration = SnackbarDuration.Long
                                    )
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticError)
                ) { Text(stringResource(R.string.erase_local_data)) }
            },
            dismissButton = {
                TextButton(onClick = { showEraseLocalDataDialog = false }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest  = { if (!deleteInProgress) showDeleteDialog = false },
            containerColor    = AiriCard,
            titleContentColor = AiriTheme.onSurface,
            textContentColor  = AiriTheme.onSurface.copy(alpha = 0.7f),
            shape             = AIRIShapes.xl,
            title = {
                Text(stringResource(R.string.delete_account), fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.delete_account_message))
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(
                            checked = deleteAcknowledged,
                            onCheckedChange = { deleteAcknowledged = it },
                            enabled = !deleteInProgress
                        )
                        Text(stringResource(R.string.delete_account_acknowledgement))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteDialog = false
                        scope.launch {
                            // Account deletion is irreversible (8-step wipe). Require
                            // biometric confirmation before proceeding.
                            val activity = context as? FragmentActivity
                            if (activity != null) {
                                val availability = BiometricGatekeeper.checkAvailability(activity)
                                if (availability == BiometricGatekeeper.Availability.NOT_ENROLLED) {
                                    snackbarHost.showSnackbar(context.getString(R.string.delete_account_error_generic))
                                    return@launch
                                }
                                val confirmed = BiometricGatekeeper.authenticate(
                                    activity = activity,
                                    title    = context.getString(R.string.delete_account),
                                    subtitle = context.getString(R.string.delete_account_message)
                                )
                                if (!confirmed) return@launch
                            }
                            deleteInProgress = true
                            deleteFailureMessage = null
                            // Orchestrates all 8 steps (WorkManager stop, Firebase
                            // deletion, Room wipe, filesystem wipe, credential wipe,
                            // preference reset, cache wipe, local sign-out).
                            when (val result = coordinator.deleteAccount()) {
                                is DataDeletionCoordinator.DeletionResult.Success -> {
                                    deleteInProgress = false
                                    onLogout()
                                }
                                is DataDeletionCoordinator.DeletionResult.PartialSuccess -> {
                                    deleteInProgress = false
                                    deleteFailureMessage = context.getString(R.string.delete_account_progress_partial)
                                }
                                is DataDeletionCoordinator.DeletionResult.RemoteDataDeletionUnavailable -> {
                                    deleteInProgress = false
                                    deleteFailureMessage = result.message
                                    snackbarHost.showSnackbar(
                                        message = result.message.ifBlank {
                                            context.getString(R.string.delete_account_error_generic)
                                        },
                                        actionLabel = context.getString(R.string.ok),
                                        duration = SnackbarDuration.Long
                                    )
                                }
                                is DataDeletionCoordinator.DeletionResult.RemoteDataDeletionFailed -> {
                                    deleteInProgress = false
                                    deleteFailureMessage = result.message
                                    snackbarHost.showSnackbar(
                                        message = result.message.ifBlank {
                                            context.getString(R.string.delete_account_error_generic)
                                        },
                                        actionLabel = context.getString(R.string.ok),
                                        duration = SnackbarDuration.Long
                                    )
                                }
                                is DataDeletionCoordinator.DeletionResult.FirebaseAuthFailed -> {
                                    deleteInProgress = false
                                    val msg = if (result.requiresReauth)
                                        context.getString(R.string.delete_account_reauth_required)
                                    else
                                        result.message.ifBlank {
                                            context.getString(R.string.delete_account_error_generic)
                                        }
                                    deleteFailureMessage = msg
                                    snackbarHost.showSnackbar(
                                        message     = msg,
                                        actionLabel = context.getString(R.string.ok),
                                        duration    = SnackbarDuration.Long
                                    )
                                }
                            }
                        }
                    },
                    enabled = deleteAcknowledged && !deleteInProgress,
                    colors = ButtonDefaults.buttonColors(containerColor = SemanticError)
                ) { Text(stringResource(R.string.delete_account)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            }
        )
    }

    if (deleteInProgress) {
        AlertDialog(
            onDismissRequest = {},
            containerColor = AiriCard,
            title = { Text(stringResource(R.string.delete_account_progress_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        when (deletionProgress.phase) {
                            DataDeletionCoordinator.DeletionPhase.WAITING_FOR_NETWORK -> stringResource(R.string.delete_account_progress_waiting)
                            DataDeletionCoordinator.DeletionPhase.PARTIAL_FAILURE -> stringResource(R.string.delete_account_progress_partial)
                            else -> stringResource(R.string.delete_account_progress_running)
                        }
                    )
                }
            },
            confirmButton = {}
        )
    }

    deleteFailureMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { deleteFailureMessage = null },
            title = { Text(stringResource(R.string.delete_account_error_generic)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { deleteFailureMessage = null }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }
}

@Composable
private fun ConsentToggleRow(
    label: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = AiriTheme.onSurface, style = MaterialTheme.typography.bodyMedium)
            Text(summary, color = AiriTheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
