package com.airi.assistant.ui.screens

import com.airi.assistant.ui.components.rememberConfirmAction
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import android.app.Activity
import com.airi.assistant.ui.theme.*

import com.airi.assistant.ui.theme.AiriTheme
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.airi.assistant.R
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.connector.ConnectorAccessProfile
import com.airi.assistant.connector.ConnectorRolloutRegistry
import com.airi.assistant.connector.app.github.GithubAuthorizationFailureCode
import com.airi.assistant.connector.app.github.GithubAuthorizationState
import com.airi.assistant.ui.components.ConnectorAccessProfileDialog
import com.airi.assistant.ui.components.OnResumeEffect
import com.airi.assistant.ui.components.BrandIcon
import com.airi.assistant.ui.components.brandIconRes
import android.content.Intent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.airi.assistant.ui.viewmodel.IntegrationsViewModel
import com.airi.assistant.ui.viewmodel.IntegrationReadiness
import com.airi.assistant.ui.viewmodel.IntegrationReadinessPolicy
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val providerTokenConnectorIds = setOf("gitlab", "linear", "slack", "discord", "asana", "todoist", "figma", "airtable", "zoom")

private fun integrationIcon(id: String) = when {
    id.contains("github") -> Icons.Outlined.Code
    id.contains("google") || id.contains("calendar") -> Icons.Outlined.Link
    id.contains("telegram") -> Icons.AutoMirrored.Outlined.Send
    id.contains("microsoft") || id.contains("gmail") -> Icons.Outlined.Email
    id.contains("drive") || id.contains("dropbox") || id.contains("box") -> Icons.Outlined.FolderOpen
    id.contains("notion") || id.contains("mcp") || id.contains("n8n") -> Icons.Outlined.Extension
    id.contains("slack") || id.contains("discord") -> Icons.Outlined.Forum
    else -> Icons.Outlined.Settings
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IntegrationsScreen(
    onBack: () -> Unit,
    initialConnectorId: String? = null,
    onOpenConnectors: () -> Unit = {},
    onOpenRepositories: () -> Unit = {},
) {
    val askConfirm = rememberConfirmAction()
    val context = LocalContext.current
    val vm: IntegrationsViewModel = viewModel()
    val items by vm.items.collectAsState()
    val githubProjectAuthorization by vm.githubProjectAuthorization.collectAsState()
    val githubProjectRepositories by vm.githubProjectRepositories.collectAsState()
    val dialog by vm.dialog.collectAsState()
    val accessProfileRequest by vm.accessProfileRequest.collectAsState()
    val googleFeedback by vm.googleFeedback.collectAsState()
    val focusedMeta = remember(initialConnectorId) {
        initialConnectorId?.let { id ->
            runCatching {
                ServiceLocator.connectorRegistry.catalogMeta().firstOrNull { it.id == id }
                    ?: ServiceLocator.connectorRegistry.get(id)?.meta()
            }.getOrNull()
        }
    }
    val focusedIntegration = items.firstOrNull { it.id == initialConnectorId }
    val authorizationAvailable = initialConnectorId == null ||
        ConnectorRolloutRegistry.isAuthorizationAvailable(initialConnectorId)
    val locale = LocalConfiguration.current.locales[0]
    val snackbarHostState = remember { SnackbarHostState() }
    // Returning from the external browser (or any other screen) re-reads the state of
    // every connector card, not only GitHub.
    OnResumeEffect { vm.onScreenResumed() }
    LaunchedEffect(googleFeedback) {
        googleFeedback?.let { feedback ->
            snackbarHostState.showSnackbar(context.getString(feedback))
            vm.consumeGoogleFeedback()
        }
    }
    val googleAuthorizationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        when {
            result.data != null -> vm.onGoogleDataAuthorizationResult(result.data, context)
            result.resultCode == Activity.RESULT_CANCELED -> vm.onGoogleDataAuthorizationCancelled()
            else -> vm.onGoogleDataAuthorizationFailed()
        }
    }
    LaunchedEffect(vm) {
        vm.refresh()
        vm.googleAuthorizationEffects.collect { effect ->
            when (effect) {
                is IntegrationsViewModel.GoogleAuthorizationEffect.LaunchIdentity -> {
                    // vm.authenticateGoogle() remains available for legacy callers;
                    // this screen supplies the Activity context for account UI.
                    vm.authenticateGoogle(context)
                }
                is IntegrationsViewModel.GoogleAuthorizationEffect.LaunchConsent -> {
                    googleAuthorizationLauncher.launch(
                        IntentSenderRequest.Builder(effect.pendingIntent.intentSender).build()
                    )
                }
                is IntegrationsViewModel.GoogleAuthorizationEffect.LaunchBrowser -> {
                    if (!context.tryStartActivity(effect.intent)) {
                        snackbarHostState.showSnackbar(context.getString(R.string.integration_no_browser))
                    }
                }
            }
        }
    }
    // Entering this screen never starts authorization by itself. A provider
    // flow starts only from an explicit user action (the connect button below):
    // an automatic launch re-opened the browser every time the screen was
    // re-created, which produced the "same button again" loop.

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AiriTheme.background.copy(alpha = 0.65f)
                ),
                title = {
                    Text(
                        focusedMeta?.presentation(locale)?.name
                            ?: focusedIntegration?.name
                            ?: stringResource(R.string.integrations_title),
                        color = AiriTheme.onBackground,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            tint = AiriTheme.onBackground
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (initialConnectorId == null) item {
                Column {
                    Text(
                        stringResource(R.string.integrations_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AiriTheme.onBackground
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.integrations_section_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = AiriTheme.onSurfaceVariant,
                        lineHeight = 18.sp
                    )
                }
            }

            if (initialConnectorId == null) items(items, key = { it.id }) { item ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    IntegrationCard(
                        item = item,
                        onConnect = {
                            when (item.id) {
                                "github" -> vm.connectGithubProject()
                                "telegram" -> vm.beginConnectorAuthorization("telegram", context)
                                "notion", "notion_mcp" -> vm.openNotionDialog()
                                "zapier" -> vm.beginConnectorAuthorization("zapier", context)
                                "microsoft_graph" -> vm.beginConnectorAuthorization("microsoft_graph", context)
                                in providerTokenConnectorIds -> vm.beginConnectorAuthorization(item.id, context)
                                "google" -> vm.beginConnectorAuthorization("google", context)
                            }
                        },
                        onDisconnect = { askConfirm(R.string.confirm_disconnect_title, R.string.confirm_disconnect_body) { vm.disconnect(item.id) } },
                        // GitHub is project-scoped: its panel below owns connect/disconnect.
                        showActions = item.id != "github",
                    )
                    if (item.id == "github") {
                        GithubProjectAuthorizationPanel(
                            state = githubProjectAuthorization,
                            repositories = githubProjectRepositories,
                            onConnect = vm::connectGithubProject,
                            onDisconnect = { askConfirm(R.string.confirm_disconnect_title, R.string.confirm_disconnect_body) { vm.disconnectGithubProject() } },
                            onRefreshRepositories = vm::refreshGithubRepositories,
                            onRepositorySelected = vm::setGithubRepositorySelected,
                            onSaveRepositories = vm::saveGithubRepositorySelection,
                        )
                        if (item.isReady) {
                            OutlinedButton(onClick = onOpenRepositories, modifier = Modifier.fillMaxWidth(), shape = AIRIShapes.md) {
                                Text(stringResource(R.string.integration_browse_repositories), color = AiriTheme.onSurface)
                            }
                        }
                    }
                }
            }

            if (initialConnectorId == null) item(key = "all_connectors") {
                OutlinedButton(onClick = onOpenConnectors, modifier = Modifier.fillMaxWidth(), shape = AIRIShapes.md) {
                    Icon(Icons.Outlined.Hub, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.integration_all_connectors), color = AiriTheme.onSurface)
                }
            }

            if (initialConnectorId != null) {
                item(key = "focused_connector_context") {
                    androidx.compose.material3.Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                focusedMeta?.presentation(locale)?.name ?: focusedIntegration?.name ?: initialConnectorId,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = AiriTheme.onSurface,
                            )
                            Text(
                                focusedMeta?.presentation(locale)?.description
                                    ?: focusedIntegration?.description
                                    ?: stringResource(R.string.connector_auth_context_description),
                                style = MaterialTheme.typography.bodyMedium,
                                color = AiriTheme.onSurfaceVariant,
                            )
                            Text(
                                stringResource(R.string.connector_auth_context_targeted),
                                style = MaterialTheme.typography.labelMedium,
                                color = AiriTheme.onSurfaceVariant,
                            )
                            if (authorizationAvailable) {
                                androidx.compose.material3.OutlinedButton(
                                    onClick = { vm.beginConnectorAuthorization(initialConnectorId, context) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(stringResource(R.string.connector_auth_retry)) }
                            } else {
                                // Not ready yet: report it honestly instead of offering a
                                // button that can only end in an error message.
                                Text(
                                    stringResource(R.string.connector_auth_unavailable_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AiriTheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                focusedIntegration?.let { focusedItem ->
                    item(key = "focused_integration_${focusedItem.id}") {
                        IntegrationCard(
                            item = focusedItem,
                            onConnect = {
                                if (focusedItem.id == "github") vm.connectGithubProject()
                                else vm.beginConnectorAuthorization(focusedItem.id, context)
                            },
                            onDisconnect = { askConfirm(R.string.confirm_disconnect_title, R.string.confirm_disconnect_body) { vm.disconnect(focusedItem.id) } },
                            showActions = focusedItem.id != "github",
                        )
                    }
                    if (focusedItem.id == "github") item(key = "github_project_authorization") {
                        GithubProjectAuthorizationPanel(
                            state = githubProjectAuthorization,
                            repositories = githubProjectRepositories,
                            onConnect = vm::connectGithubProject,
                            onDisconnect = { askConfirm(R.string.confirm_disconnect_title, R.string.confirm_disconnect_body) { vm.disconnectGithubProject() } },
                            onRefreshRepositories = vm::refreshGithubRepositories,
                            onRepositorySelected = vm::setGithubRepositorySelected,
                            onSaveRepositories = vm::saveGithubRepositorySelection,
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
    if (dialog is IntegrationsViewModel.DialogState.Telegram) {
        val state = dialog as IntegrationsViewModel.DialogState.Telegram
        TokenDialog(
            title = stringResource(R.string.integration_telegram_dialog_title),
            integrationBrand = brandIconRes("telegram"),
            steps = stringArrayResource(R.array.integration_telegram_steps).toList(),
            inputLabel = stringResource(R.string.integration_telegram_token_label),
            inputHint = "123456789:AAxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx",
            token = state.token,
            loading = state.loading,
            error = state.error,
            onTokenChange = { vm.updateTelegramToken(it) },
            onConfirm = { vm.connectTelegram() },
            onDismiss = { vm.closeDialog() }
        )
    }
    if (dialog is IntegrationsViewModel.DialogState.Notion) {
        val state = dialog as IntegrationsViewModel.DialogState.Notion
        TokenDialog(
            title = stringResource(R.string.connect_notion),
            steps = stringArrayResource(R.array.integration_notion_steps).toList(),
            inputLabel = stringResource(R.string.integration_notion_token_label),
            inputHint = "secret_xxxxxxxxxxxxxxxxxxxx",
            token = state.token,
            loading = state.loading,
            error = state.error,
            onTokenChange = { vm.updateNotionToken(it) },
            onConfirm = { vm.connectNotion() },
            onDismiss = { vm.closeDialog() }
        )
    }
    if (dialog is IntegrationsViewModel.DialogState.ProviderToken) {
        val state = dialog as IntegrationsViewModel.DialogState.ProviderToken
        TokenDialog(
            title = stringResource(R.string.connect_provider, state.provider),
            steps = stringArrayResource(R.array.integration_provider_steps)
                .map { it.replace("{provider}", state.provider) },
            inputLabel = state.credentialLabel,
            inputHint = stringResource(R.string.integration_credential_hint),
            token = state.token,
            loading = state.loading,
            error = state.error,
            onTokenChange = vm::updateProviderToken,
            onConfirm = vm::connectProviderToken,
            onDismiss = vm::closeDialog,
        )
    }
    accessProfileRequest?.let { request ->
        ConnectorAccessProfileDialog(
            title = stringResource(R.string.connector_access_dialog_title, request.connectorId),
            description = stringResource(R.string.connector_access_dialog_description),
            currentProfile = request.currentProfile,
            availableProfiles = request.allowedProfiles,
            deleteAvailable = request.deleteAvailable,
            deleteGranted = request.deleteGranted,
            onDeleteGrantedChange = { /* persisted atomically with the selected profile */ },
            onConfirmWithDelete = { profile, delete -> vm.chooseAccessProfile(profile, delete, presentationContext = context) },
            onConfirm = { profile -> vm.chooseAccessProfile(profile, presentationContext = context) },
            onDismiss = vm::cancelAccessProfileRequest,
        )
    }
}

@Composable
private fun IntegrationCard(
    item: IntegrationsViewModel.IntegrationItem,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    connectLabelRes: Int? = null,
    connectedAsLabelRes: Int? = null,
    showActions: Boolean = true,
) {
    val ready = item.isReady
    val borderColor = if (ready) SemanticSuccess.copy(alpha = 0.35f)
    else AiriTheme.outline

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, AIRIShapes.xl),
        shape = AIRIShapes.xl,
        color = if (ready) AiriTheme.surfaceVariant else AiriTheme.surface,
        contentColor = AiriTheme.onSurface,
        tonalElevation = 0.dp
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val brand = brandIconRes(item.id)
                if (brand != null) {
                    BrandIcon(brand, contentDescription = null, size = 52.dp)
                } else {
                    Icon(integrationIcon(item.id), contentDescription = null, tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        item.name,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 20.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    StatusBadge(item.readiness)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                item.description,
                style = MaterialTheme.typography.bodySmall,
                color = AiriTheme.onSurfaceVariant,
                lineHeight = 18.sp
            )
            AnimatedVisibility(
                visible = item.readiness != IntegrationReadiness.DISCONNECTED && item.connectedAs.isNotBlank(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Column {
                    Spacer(Modifier.height(10.dp))
                    Divider(color = AiriTheme.outline.copy(alpha = 0.45f))
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(connectedAsLabelRes ?: R.string.integration_connected_as),
                            style = MaterialTheme.typography.labelSmall,
                            color = AiriTheme.onBackground.copy(alpha = 0.42f)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = SemanticSuccess,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        // Force LTR for the connected-as identifier so usernames
                        // such as "@octocat" render in their natural direction
                        // even when the device is in an RTL locale.
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                item.connectedAs,
                                style = MaterialTheme.typography.labelMedium,
                                color = SemanticSuccess,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        }
                    }
                    if (item.lastUpdated > 0L) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            stringResource(R.string.integration_last_updated, formatTime(item.lastUpdated)),
                            style = MaterialTheme.typography.labelSmall,
                            color = AiriTheme.outline,
                            modifier = Modifier.padding(start = 20.dp)
                        )
                    }
                }
            }
            // Use a full-width button (instead of Arrangement.End) so the
            // "Connect" / "Disconnect" affordance is reliably tappable even on
            // small screens and in RTL layouts.
            if (showActions) Spacer(Modifier.height(14.dp))
            if (!showActions) {
                // Actions are provided by a dedicated panel.
            } else if (ready) {
                OutlinedButton(
                    onClick  = onDisconnect,
                    modifier = Modifier.fillMaxWidth(),
                    colors   = ButtonDefaults.outlinedButtonColors(
                        contentColor = SemanticError
                    ),
                    shape = AIRIShapes.md
                ) {
                    Text(stringResource(R.string.integration_disconnect))
                }
            } else {
                Button(
                    onClick  = onConnect,
                    modifier = Modifier.fillMaxWidth(),
                    colors   = ButtonDefaults.buttonColors(
                        containerColor = AiriTheme.onSurface.copy(alpha = 0.12f),
                        contentColor = AiriTheme.onSurface
                    ),
                    shape = AIRIShapes.md
                ) {
                    Text(stringResource(connectLabelRes ?: R.string.integration_connect), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold)
                }
                // A signed-in identity without data access must still be removable.
                if (item.readiness == IntegrationReadiness.AUTHORIZATION_REQUIRED) {
                    TextButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.integration_disconnect), color = SemanticError)
                    }
                }
            }
        }
    }
}

@Composable
private fun GithubProjectAuthorizationPanel(
    state: IntegrationsViewModel.GithubProjectAuthorizationUiState,
    repositories: IntegrationsViewModel.GithubProjectRepositoryUiState,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRefreshRepositories: () -> Unit,
    onRepositorySelected: (Long, Boolean) -> Unit,
    onSaveRepositories: () -> Unit,
) {
    val authorizationState = state.authorizationState
    val ready = authorizationState as? GithubAuthorizationState.Ready
    val failure = (authorizationState as? GithubAuthorizationState.Failed)?.failure
    val statusLabel = when (authorizationState) {
        GithubAuthorizationState.SignedOut -> stringResource(R.string.github_project_status_disconnected)
        is GithubAuthorizationState.AwaitingAuthorization -> stringResource(R.string.github_project_status_awaiting)
        is GithubAuthorizationState.Exchanging -> stringResource(R.string.github_project_status_exchanging)
        is GithubAuthorizationState.Ready -> if (state.runtimeReady) {
            stringResource(R.string.github_project_status_connected)
        } else {
            stringResource(R.string.github_project_status_runtime_unavailable)
        }
        is GithubAuthorizationState.Expired -> stringResource(R.string.github_project_status_expired)
        is GithubAuthorizationState.Revoked -> if (authorizationState.remoteRevocationConfirmed) {
            stringResource(R.string.github_project_status_revoked_remote)
        } else {
            stringResource(R.string.github_project_status_revoked_local)
        }
        GithubAuthorizationState.Cancelled -> stringResource(R.string.github_project_status_cancelled)
        is GithubAuthorizationState.Failed -> ""
    }

    Surface(
        modifier = Modifier.fillMaxWidth().border(1.dp, AiriTheme.outline, AIRIShapes.xl),
        shape = AIRIShapes.xl,
        color = AiriTheme.surfaceVariant,
        contentColor = AiriTheme.onSurface,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.github_project_auth_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = AiriTheme.onSurface,
            )
            Text(
                stringResource(R.string.github_project_auth_description),
                style = MaterialTheme.typography.bodySmall,
                color = AiriTheme.onSurfaceVariant,
            )
            if (state.projectId == null) {
                Text(
                    stringResource(R.string.github_project_no_active),
                    style = MaterialTheme.typography.bodyMedium,
                    color = AiriTheme.onSurfaceVariant,
                )
            } else {
                Text(
                    stringResource(R.string.github_project_current_project, state.projectName.orEmpty()),
                    style = MaterialTheme.typography.labelMedium,
                    color = AiriTheme.onSurfaceVariant,
                )
                if (ready == null && failure == null) {
                    Text(statusLabel, style = MaterialTheme.typography.bodyMedium, color = AiriTheme.onSurface)
                }
                if (ready != null) {
                    Text(
                        statusLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state.runtimeReady) SemanticSuccess else AiriTheme.onSurfaceVariant,
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            "@${ready.session.accountLogin}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (state.runtimeReady) SemanticSuccess else AiriTheme.onSurfaceVariant,
                        )
                    }
                    GithubProjectRepositoriesPanel(
                        state = repositories,
                        onRefresh = onRefreshRepositories,
                        onSelected = onRepositorySelected,
                        onSave = onSaveRepositories,
                    )
                }
                if (failure != null) {
                    Surface(color = Color(0xFF7F1D1D).copy(alpha = 0.18f), shape = AIRIShapes.md) {
                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Text(
                                    failure.code.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = Color(0xFFFF8A8A),
                                )
                            }
                            Text(
                                stringResource(githubAuthorizationFailureMessage(failure.code)),
                                style = MaterialTheme.typography.bodySmall,
                                color = AiriTheme.onSurface,
                            )
                        }
                    }
                }
            }
            if (state.projectId != null) {
                if (ready != null) {
                    OutlinedButton(
                        onClick = onDisconnect,
                        enabled = !state.isLoading,
                        modifier = Modifier.fillMaxWidth(),
                        shape = AIRIShapes.md,
                    ) {
                        if (state.isLoading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text(stringResource(R.string.github_project_action_disconnect))
                    }
                } else {
                    val actionLabel = when (authorizationState) {
                        is GithubAuthorizationState.Expired -> R.string.github_project_action_reconnect
                        is GithubAuthorizationState.Failed -> R.string.github_project_action_retry
                        else -> R.string.github_project_action_connect
                    }
                    Button(
                        onClick = onConnect,
                        enabled = !state.isLoading && authorizationState !is GithubAuthorizationState.AwaitingAuthorization &&
                            authorizationState !is GithubAuthorizationState.Exchanging,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = AiriTheme.onSurface.copy(alpha = 0.12f), contentColor = AiriTheme.onSurface),
                        shape = AIRIShapes.md,
                    ) {
                        if (state.isLoading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text(stringResource(actionLabel), color = AiriTheme.onBackground, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun GithubProjectRepositoriesPanel(
    state: IntegrationsViewModel.GithubProjectRepositoryUiState,
    onRefresh: () -> Unit,
    onSelected: (Long, Boolean) -> Unit,
    onSave: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.github_project_repositories_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = AiriTheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRefresh, enabled = !state.isLoading && !state.isSaving) {
                Text(stringResource(R.string.github_project_repositories_refresh))
            }
        }
        when {
            state.isLoading -> Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.github_project_repositories_loading), style = MaterialTheme.typography.bodySmall)
            }
            state.error != null -> Surface(
                color = Color(0xFF7F1D1D).copy(alpha = 0.18f),
                shape = AIRIShapes.md,
            ) {
                Text(
                    stringResource(githubAuthorizationFailureMessage(state.error.code)),
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.onSurface,
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                )
            }
            !state.hasLoaded -> Text(
                stringResource(R.string.github_project_repositories_not_loaded),
                style = MaterialTheme.typography.bodySmall,
                color = AiriTheme.onSurfaceVariant,
            )
            state.repositories.isEmpty() -> Text(
                stringResource(R.string.github_project_repositories_empty),
                style = MaterialTheme.typography.bodySmall,
                color = AiriTheme.onSurfaceVariant,
            )
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(state.repositories, key = { "github_repository_${it.repositoryId}" }) { repository ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = repository.repositoryId in state.selectedRepositoryIds,
                                onCheckedChange = { checked -> onSelected(repository.repositoryId, checked) },
                                enabled = !state.isSaving,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(
                                        "${repository.owner}/${repository.name}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = AiriTheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (repository.permissions.isNotEmpty()) {
                                    Text(
                                        repository.permissions.entries.joinToString(" · ") {
                                            "${it.key}: ${it.value.name.lowercase(Locale.ROOT)}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AiriTheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                Button(
                    onClick = onSave,
                    enabled = state.hasUnsavedChanges && !state.isSaving,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = AiriTheme.onSurface.copy(alpha = 0.12f), contentColor = AiriTheme.onSurface),
                    shape = AIRIShapes.md,
                ) {
                    if (state.isSaving) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text(stringResource(R.string.github_project_repositories_save), color = AiriTheme.onBackground)
                }
            }
        }
    }
}

private fun githubAuthorizationFailureMessage(code: GithubAuthorizationFailureCode): Int = when (code) {
    GithubAuthorizationFailureCode.BROKER_NOT_CONFIGURED -> R.string.github_project_error_broker_not_configured
    GithubAuthorizationFailureCode.INVALID_PROJECT -> R.string.github_project_error_invalid_project
    GithubAuthorizationFailureCode.INVALID_CALLBACK, GithubAuthorizationFailureCode.INVALID_STATE -> R.string.github_project_error_invalid_callback
    GithubAuthorizationFailureCode.PROJECT_MISMATCH -> R.string.github_project_error_project_mismatch
    GithubAuthorizationFailureCode.NETWORK_ERROR, GithubAuthorizationFailureCode.PROVIDER_UNAVAILABLE -> R.string.github_project_error_network
    GithubAuthorizationFailureCode.ACCESS_DENIED -> R.string.github_project_error_access_denied
    GithubAuthorizationFailureCode.INSUFFICIENT_PERMISSIONS, GithubAuthorizationFailureCode.HTTP_FORBIDDEN -> R.string.github_project_error_permissions
    GithubAuthorizationFailureCode.SESSION_EXPIRED, GithubAuthorizationFailureCode.SESSION_REVOKED,
    GithubAuthorizationFailureCode.HTTP_UNAUTHORIZED -> R.string.github_project_error_expired
    GithubAuthorizationFailureCode.SECURE_STORAGE_UNAVAILABLE -> R.string.github_project_error_storage
    GithubAuthorizationFailureCode.CORRUPT_SESSION -> R.string.github_project_error_corrupt
    GithubAuthorizationFailureCode.RATE_LIMITED -> R.string.github_project_error_rate_limited
    GithubAuthorizationFailureCode.HTTP_NOT_FOUND, GithubAuthorizationFailureCode.HTTP_CONFLICT,
    GithubAuthorizationFailureCode.HTTP_INVALID_REQUEST, GithubAuthorizationFailureCode.HTTP_FAILURE ->
        R.string.github_project_error_generic
}
@Composable
private fun StatusBadge(readiness: IntegrationReadiness) {
    val ready = readiness == IntegrationReadiness.READY
    val authorizationRequired = readiness == IntegrationReadiness.AUTHORIZATION_REQUIRED
    val accent = when {
        ready -> SemanticSuccess
        authorizationRequired -> AiriTheme.colorScheme.tertiary
        else -> AiriTheme.onSurface.copy(alpha = 0.35f)
    }
    val bgColor = if (ready || authorizationRequired) accent.copy(alpha = 0.15f) else AiriTheme.outline
    val textColor = if (ready || authorizationRequired) accent else AiriTheme.onSurface.copy(alpha = 0.45f)
    val label = when (readiness) {
        IntegrationReadiness.READY -> stringResource(R.string.integration_status_connected)
        IntegrationReadiness.AUTHORIZATION_REQUIRED -> stringResource(R.string.integration_status_authorization_required)
        IntegrationReadiness.DISCONNECTED -> stringResource(R.string.integration_status_offline)
    }

    Row(
        modifier = Modifier
            .clip(AIRIShapes.xl)
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(accent)
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            fontWeight = FontWeight.SemiBold
        )
    }
}
@Composable
private fun TokenDialog(
    title: String,
    steps: List<String>,
    integrationBrand: Int? = null,
    inputLabel: String,
    inputHint: String,
    token: String,
    loading: Boolean,
    error: String?,
    onTokenChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        // Keeps pasted credentials out of screenshots and screen recordings.
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = { if (!loading) onDismiss() },
        containerColor = AiriTheme.surface,
        shape = AIRIShapes.xl,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                integrationBrand?.let {
                    BrandIcon(it, contentDescription = null, size = 32.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    title,
                    fontWeight = FontWeight.Bold,
                    color = AiriTheme.onBackground,
                    style = MaterialTheme.typography.titleLarge
                )
            }
        },
        text = {
            Column {
                // Instructions
                Text(
                    stringResource(R.string.integration_dialog_steps_title),
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))

                steps.forEachIndexed { index, step ->
                    Row(
                        modifier = Modifier.padding(vertical = 3.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(AiriTheme.onSurfaceVariant.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "${index + 1}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = AiriTheme.onBackground
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            step,
                            style = MaterialTheme.typography.bodySmall,
                            color = AiriTheme.onBackground.copy(alpha = 0.82f),
                            lineHeight = 18.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))
                Divider(color = AiriTheme.onBackground.copy(alpha = 0.08f))
                Spacer(Modifier.height(16.dp))

                // Token input — forced to LTR so the placeholder examples
                // ("ghp_…", "123456789:AA…") and any pasted token render in
                // their natural left-to-right form even on RTL devices.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        value = token,
                        onValueChange = onTokenChange,
                        label = { Text(inputLabel, color = AiriTheme.onSurfaceVariant) },
                        placeholder = {
                            Text(
                                inputHint,
                                color = AiriTheme.outline,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        enabled = !loading,
                        isError = error != null,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = AiriTheme.onSurface,
                            unfocusedTextColor = AiriTheme.onSurface,
                            focusedBorderColor = AiriTheme.onSurfaceVariant,
                            unfocusedBorderColor = AiriTheme.onSurface.copy(alpha = 0.25f),
                            errorBorderColor = SemanticError,
                            cursorColor = AiriTheme.onSurfaceVariant
                        )
                    )
                }

                // Error message
                AnimatedVisibility(visible = error != null) {
                    Row(
                        modifier = Modifier.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Warning,
                            contentDescription = null,
                            tint = SemanticError,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            error ?: "",
                            style = MaterialTheme.typography.labelSmall,
                            color = SemanticError
                        )
                    }
                }

                // Loading indicator
                AnimatedVisibility(visible = loading) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = AiriTheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            stringResource(R.string.integration_dialog_validating),
                            style = MaterialTheme.typography.labelSmall,
                            color = AiriTheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !loading && token.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AiriTheme.onSurface.copy(alpha = 0.12f),
                    contentColor = AiriTheme.onSurface,
                    disabledContainerColor = AiriTheme.onSurface.copy(alpha = 0.06f)
                )
            ) {
                Text(stringResource(R.string.integration_connect), color = AiriTheme.onSurface)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !loading
            ) {
                Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
            }
        }
    )
}
private fun formatTime(timestamp: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun android.content.Context.tryStartActivity(intent: Intent): Boolean =
    runCatching { startActivity(intent) }.isSuccess
