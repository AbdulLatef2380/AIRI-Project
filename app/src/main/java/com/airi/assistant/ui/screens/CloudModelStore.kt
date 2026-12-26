package com.airi.assistant.ui.screens

import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import com.airi.assistant.ui.theme.*

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.execution.ExecutionMode
import com.airi.assistant.execution.cloud.EmbeddedProviderConfig
import com.airi.assistant.execution.prefs.ExecModePreferences
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.viewmodel.ChatViewModel
import com.airi.assistant.ui.viewmodel.ModelUiState
import com.airi.assistant.execution.modelcenter.ModelSelection
import com.airi.assistant.execution.modelcenter.ModelSelectionMode
import com.airi.assistant.core.ServiceLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R

/**
 * Cloud & Hybrid Model Store section for [ModelSettingsScreen].
 *
 * Renders three sub-sections:
 *  1. Active inference mode selector (LOCAL / CLOUD / HYBRID)
 *  2. Free built-in providers catalog ([EmbeddedProviderConfig.catalog])
 *  3. Advanced: manual remote endpoint entry (llama-server / OpenAI-compat)
 *
 * Integration points:
 *  - [ChatViewModel.activateBuiltinProvider] → sets active provider + refreshes [ModelUiState.isCloudReady]
 *  - [ChatViewModel.activateRemoteModel] → sets active remote + refreshes isCloudReady
 *  - [ChatViewModel.clearCloudModel] → deactivates + refreshes
 *  - [ChatViewModel.setExecutionMode] → persists + refreshes
 */
@Composable
fun CloudModelStoreSection(
    viewModel: ChatViewModel,
    modelState: ModelUiState
) {
    val context = LocalContext.current
    val scope   = rememberCoroutineScope()

    var showLocalEndpointDialog by remember { mutableStateOf<EmbeddedProviderConfig.ProviderConfig?>(null) }
    var localEndpointDraft by remember { mutableStateOf("") }
    var showAdvanced   by remember { mutableStateOf(false) }

    val execPrefs = remember { viewModel.getExecModePrefs() }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(CosmicAccentAlt.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.Cloud, contentDescription = null,
                    tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(stringResource(R.string.cloud_models_title), fontWeight = FontWeight.Bold,
                    color = AiriTheme.onBackground, fontSize = 15.sp)
                Text(stringResource(R.string.cloud_models_subtitle),
                    color = AiriTheme.onSurfaceVariant.copy(alpha = 0.45f), fontSize = 11.sp)
            }
        }
        CloudInferenceModePicker(
            execPrefs  = execPrefs,
            onModeSet  = { mode ->
                viewModel.setExecutionMode(mode)
                if (mode != ExecutionMode.LOCAL_ONLY) {
                    viewModel.grantInternetPermission(true)
                }
            }
        )

        Spacer(Modifier.height(8.dp))
        ProviderCardsSection(
            viewModel = viewModel,
            modelState = modelState,
            onConnectLocal = { config ->
                localEndpointDraft = EmbeddedProviderConfig.getLocalEndpoint(context, config)
                showLocalEndpointDialog = config
            },
        )

        Spacer(Modifier.height(8.dp))
        Surface(
            onClick = { showAdvanced = !showAdvanced },
            color   = Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AIRIShapes.md)
                    .background(AiriTheme.outline)
                    .border(1.dp, AiriTheme.outline, AIRIShapes.md)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.SettingsEthernet, contentDescription = null,
                    tint = AiriTheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.cloud_custom_endpoint_label), color = AiriTheme.onBackground, fontSize = 13.sp,
                        fontWeight = FontWeight.Medium)
                    Text(stringResource(R.string.cloud_custom_endpoint_desc),
                        color = AiriTheme.onSurfaceVariant, fontSize = 11.sp)
                }
                Icon(
                    if (showAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null, tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        AnimatedVisibility(visible = showAdvanced,
            enter = expandVertically(), exit = shrinkVertically()) {
            AddRemoteModelInlineContent(
                viewModel = viewModel,
                onActivated = { showAdvanced = false }
            )
        }

        Spacer(Modifier.height(16.dp))
    }
    showLocalEndpointDialog?.let { cfg ->
        val endpointAllowed = com.airi.assistant.execution.cloud.LocalEndpointPolicy.isAllowed(localEndpointDraft)
        AlertDialog(
            onDismissRequest = { showLocalEndpointDialog = null },
            title = { Text(stringResource(R.string.local_endpoint_title, cfg.displayLabel)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.local_endpoint_help), fontSize = 13.sp, color = AiriTheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = localEndpointDraft,
                        onValueChange = { localEndpointDraft = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.local_endpoint_label)) },
                        placeholder = { Text(stringResource(R.string.local_endpoint_example)) },
                        isError = localEndpointDraft.isNotBlank() && !endpointAllowed,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (localEndpointDraft.isNotBlank() && !endpointAllowed) {
                        Text(
                            stringResource(R.string.local_endpoint_invalid),
                            color = AiriTheme.colorScheme.error,
                            fontSize = 12.sp,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = endpointAllowed,
                    onClick = {
                        if (viewModel.activateBuiltinProvider(cfg, localEndpointDraft)) {
                            showLocalEndpointDialog = null
                        }
                    },
                ) { Text(stringResource(R.string.connect)) }
            },
            dismissButton = {
                TextButton(onClick = { showLocalEndpointDialog = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
@Composable
private fun CloudInferenceModePicker(
    execPrefs: com.airi.assistant.execution.prefs.ExecModePreferences,
    onModeSet: (ExecutionMode) -> Unit
) {
    var selectedMode by remember { mutableStateOf(execPrefs.executionMode) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(
            Triple(ExecutionMode.LOCAL_ONLY,  Icons.Outlined.DevicesOther, stringResource(R.string.cloud_mode_local_short)),
            Triple(ExecutionMode.CLOUD_ONLY,  Icons.Outlined.Cloud,        stringResource(R.string.cloud_mode_cloud_short)),
            Triple(ExecutionMode.HYBRID,      Icons.Outlined.Bolt,         stringResource(R.string.cloud_mode_hybrid_short))
        ).forEach { (mode, icon, label) ->
            val selected = selectedMode == mode
            Surface(
                onClick = {
                    selectedMode = mode
                    onModeSet(mode)
                },
                shape = AIRIShapes.md,
                color = if (selected) CosmicAccent.copy(alpha = 0.18f)
                        else AiriTheme.outline,
                modifier = Modifier
                    .weight(1f)
                    .border(
                        1.dp,
                        if (selected) CosmicAccent.copy(alpha = 0.55f)
                        else AiriTheme.outline,
                        AIRIShapes.md
                    )
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(icon, contentDescription = label,
                        tint = AiriTheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(label,
                        color = if (selected) CosmicAccent else AiriTheme.onSurface.copy(alpha = 0.5f),
                        fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }

    // Mode description
    val modeDesc = when (selectedMode) {
        ExecutionMode.LOCAL_ONLY -> stringResource(R.string.cloud_mode_local_desc)
        ExecutionMode.CLOUD_ONLY -> stringResource(R.string.cloud_mode_cloud_desc)
        ExecutionMode.HYBRID     -> stringResource(R.string.cloud_mode_hybrid_desc)
    }
    Text(
        modeDesc,
        color = AiriTheme.outline,
        fontSize = 10.sp,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
    )
}
@Composable
private fun AddRemoteModelInlineContent(
    viewModel:   ChatViewModel,
    onActivated: () -> Unit
) {
    var modelName  by remember { mutableStateOf("") }
    var serverUrl  by remember { mutableStateOf("") }
    var apiKey     by remember { mutableStateOf("") }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var isTesting  by remember { mutableStateOf(false) }
    val executor = remember { com.airi.assistant.ai.remote.RemoteModelExecutor() }
    val scope    = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedTextField(
            value = modelName, onValueChange = { modelName = it },
            label = { Text(stringResource(R.string.model_name_label), color = AiriTheme.onSurfaceVariant) },
            placeholder = { Text(stringResource(R.string.cloud_model_name_placeholder), color = AiriTheme.outline) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = CosmicAccent,
                unfocusedBorderColor = AiriTheme.onSurface.copy(alpha = 0.15f),
                focusedTextColor = AiriTheme.onSurface, unfocusedTextColor = AiriTheme.onSurface
            )
        )
        OutlinedTextField(
            value = serverUrl, onValueChange = { serverUrl = it },
            label = { Text(stringResource(R.string.server_url), color = AiriTheme.onSurfaceVariant) },
            placeholder = { Text(stringResource(R.string.server_url), color = AiriTheme.outline) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = CosmicAccent,
                unfocusedBorderColor = AiriTheme.onSurface.copy(alpha = 0.15f),
                focusedTextColor = AiriTheme.onSurface, unfocusedTextColor = AiriTheme.onSurface
            )
        )
        OutlinedTextField(
            value = apiKey, onValueChange = { apiKey = it },
            label = { Text(stringResource(R.string.cloud_api_key_optional_label), color = AiriTheme.onSurfaceVariant) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = CosmicAccent,
                unfocusedBorderColor = AiriTheme.onSurface.copy(alpha = 0.15f),
                focusedTextColor = AiriTheme.onSurface, unfocusedTextColor = AiriTheme.onSurface
            )
        )
        testStatus?.let {
            Surface(
                shape = AIRIShapes.xs,
                color = if (it.startsWith("")) SemanticSuccess else SemanticError
            ) {
                Text(it, color = AiriTheme.onBackground, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        isTesting = true; testStatus = null
                        val remote = com.airi.assistant.ai.remote.RemoteModel(
                            id = "test", name = "test", serverUrl = serverUrl, apiKey = apiKey)
                        val ok = executor.testConnection(remote)
                        testStatus = if (ok) " Connection successful" else " Connection failed"
                        isTesting = false
                    }
                },
                enabled = serverUrl.isNotBlank() && !isTesting,
                shape = AIRIShapes.sm
            ) {
                if (isTesting) CircularProgressIndicator(modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp, color = CosmicAccent)
                else Text(stringResource(R.string.test), color = CosmicAccent, fontSize = 12.sp)
            }
            val cloudGate = com.airi.assistant.ui.components.rememberCloudNoticeGate()
            Button(
                onClick = {
                    val save = {
                    val remote = com.airi.assistant.ai.remote.RemoteModel(
                        id               = java.util.UUID.randomUUID().toString(),
                        name             = modelName.ifBlank { "Custom Server" },
                        serverUrl        = serverUrl.trimEnd('/'),
                        apiKey           = apiKey,
                        // : user-created endpoints must be flagged so
                        // migrateStaleModelNames() never renames them.
                        isCustomEndpoint = true
                    )
                    com.airi.assistant.ai.remote.RemoteModelRegistry.add(remote)
                    viewModel.activateRemoteModel(remote)
                    onActivated()
                    }
                    // A server on this device sends nothing to the cloud.
                    if (Regex("^(https?://)?(localhost|127\\.0\\.0\\.1)([:/].*)?$", RegexOption.IGNORE_CASE).matches(serverUrl.trim())) save() else cloudGate(save)
                },
                enabled = serverUrl.isNotBlank() && modelName.isNotBlank(),
                shape = AIRIShapes.sm,
                colors = ButtonDefaults.buttonColors(containerColor = CosmicAccent, contentColor = AiriTheme.background)
            ) {
                Text(stringResource(R.string.cloud_add_use), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
