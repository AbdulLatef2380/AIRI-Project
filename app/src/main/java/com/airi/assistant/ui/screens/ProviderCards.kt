package com.airi.assistant.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.airi.assistant.R
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.cloud.EmbeddedProviderConfig
import com.airi.assistant.execution.modelcenter.InitializationState
import com.airi.assistant.execution.security.SecureApiKeyStore
import com.airi.assistant.ui.theme.*
import com.airi.assistant.ui.viewmodel.ChatViewModel
import com.airi.assistant.ui.viewmodel.ModelUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One card per service. [configId] links to a built-in entry when the service has one. */
private data class HubProvider(
    val id: String,
    val title: String,
    val provider: CloudProvider,
    val configId: String? = null,
    val keyUrl: String = "",
) {
    val config get() = EmbeddedProviderConfig.catalog.firstOrNull { it.id == configId }
    val isLocal get() = config?.tier == EmbeddedProviderConfig.ProviderTier.LOCAL_SERVER
}

private val HUB_PROVIDERS = listOf(
    HubProvider("gemini", "Google AI Studio", CloudProvider.GEMINI, "gemini_flash_lite", "https://aistudio.google.com/apikey"),
    HubProvider("openai", "OpenAI", CloudProvider.OPENAI, keyUrl = "https://platform.openai.com/api-keys"),
    HubProvider("anthropic", "Anthropic", CloudProvider.ANTHROPIC, keyUrl = "https://console.anthropic.com/settings/keys"),
    HubProvider("kimi", "Kimi", CloudProvider.KIMI, keyUrl = "https://platform.moonshot.ai/console/api-keys"),
    HubProvider("openrouter", "OpenRouter", CloudProvider.OPENROUTER, "openrouter_gemini_flash", "https://openrouter.ai/keys"),
    HubProvider("groq", "Groq", CloudProvider.CUSTOM, "groq_llama3", "https://console.groq.com/keys"),
    HubProvider("ollama_local", "Ollama", CloudProvider.CUSTOM, "ollama_local"),
    HubProvider("lmstudio_local", "LM Studio", CloudProvider.CUSTOM, "lmstudio_local"),
)

@Composable
internal fun ProviderCardsSection(
    viewModel: ChatViewModel,
    modelState: ModelUiState,
    onConnectLocal: (EmbeddedProviderConfig.ProviderConfig) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val modelCenter = remember { ServiceLocator.modelCenterRepository }
    val center by modelCenter.state.collectAsState()
    var keyVersion by remember { mutableStateOf(0) }
    var keyFor by remember { mutableStateOf<HubProvider?>(null) }
    var pickerFor by remember { mutableStateOf<HubProvider?>(null) }
    val cloudGate = com.airi.assistant.ui.components.rememberCloudNoticeGate()

    val keyed by produceState(emptySet<String>(), center.initialization, keyVersion) {
        if (center.initialization !is InitializationState.Ready) return@produceState
        value = withContext(Dispatchers.IO) {
            HUB_PROVIDERS.filter { p ->
                !p.isLocal && runCatching {
                    val config = p.config
                    if (config != null) EmbeddedProviderConfig.hasKeyFor(context, config)
                    else SecureApiKeyStore(context).hasKey(p.provider)
                }.getOrDefault(false)
            }.map { it.id }.toSet()
        }
    }
    val activeConfigId = remember(modelState.isCloudReady, modelState.cloudModelName) {
        EmbeddedProviderConfig.getActiveProvider(context)?.id
    }

    when (val state = center.initialization) {
        InitializationState.Loading -> Text(
            stringResource(R.string.model_center_loading),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        is InitializationState.Failed -> TextButton(onClick = { modelCenter.retryInitialization() }) {
            Text(stringResource(R.string.model_center_initialization_failed, state.code))
        }
        InitializationState.Ready -> Unit
    }

    HUB_PROVIDERS.forEach { p ->
        val connected = p.id in keyed
        val active = modelState.isCloudReady && when {
            p.provider != CloudProvider.CUSTOM -> modelState.activeCloudProvider == p.provider
            p.id == "groq" -> activeConfigId?.startsWith("groq_") == true
            else -> activeConfigId == p.configId
        }
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            shape = AIRIShapes.xl,
            color = AiriCard,
            border = if (active) BorderStroke(1.dp, CosmicAccent) else null,
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(p.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    when {
                        active -> stringResource(R.string.model_hub_active, modelState.cloudModelName)
                        p.isLocal -> stringResource(R.string.model_hub_local)
                        connected -> stringResource(R.string.model_hub_ready)
                        else -> stringResource(R.string.model_hub_locked)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AiriTheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (p.isLocal) {
                        TextButton(onClick = { p.config?.let(onConnectLocal) }) {
                            Text(stringResource(R.string.connect))
                        }
                    } else {
                        if (connected) {
                            TextButton(onClick = {
                                pickerFor = p
                                scope.launch { modelCenter.refresh(p.id) }
                            }) { Text(stringResource(R.string.model_hub_choose)) }
                        }
                        TextButton(
                            enabled = center.initialization is InitializationState.Ready,
                            onClick = { keyFor = p },
                        ) {
                            Text(stringResource(if (connected) R.string.model_hub_change_key else R.string.model_hub_add_key))
                        }
                    }
                    if (active) {
                        TextButton(onClick = { viewModel.clearCloudModel() }) {
                            Text(stringResource(R.string.deactivate))
                        }
                    }
                }
            }
        }
    }

    keyFor?.let { p ->
        ProviderKeyDialog(
            provider = p,
            onDismiss = { keyFor = null },
            onSave = { key ->
                cloudGate {
                    scope.launch {
                        val saved = runCatching {
                            withContext(Dispatchers.IO) {
                                val config = p.config
                                if (config != null) EmbeddedProviderConfig.saveKey(context, config, key)
                                else SecureApiKeyStore(context).saveKey(p.provider, key.trim())
                            }
                        }.isSuccess
                        if (saved) {
                            keyVersion++
                            keyFor = null
                            pickerFor = p
                            modelCenter.refresh(p.id, force = true)
                        } else {
                            android.widget.Toast.makeText(context, R.string.cloud_key_save_failed, android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }
            },
        )
    }

    pickerFor?.let { p ->
        val connection = center.connections.firstOrNull { it.providerId == p.id }
        val models = center.models.filter { it.providerId == p.id }
        ModelPickerSheet(
            title = p.title,
            models = models,
            selectedModelId = modelState.cloudModelName,
            note = connection?.lastError?.safeMessage
                ?: if (models.isEmpty()) stringResource(R.string.model_hub_loading_models) else null,
            onRefresh = { scope.launch { modelCenter.refresh(p.id, force = true) } },
            onPick = { descriptor ->
                cloudGate {
                    if (viewModel.activateCatalogModel(descriptor)) pickerFor = null
                    else android.widget.Toast.makeText(context, R.string.model_hub_needs_key, android.widget.Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { pickerFor = null },
        )
    }
}

@Composable
private fun ProviderKeyDialog(provider: HubProvider, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val context = LocalContext.current
    var key by remember(provider.id) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.connect_label, provider.title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text(stringResource(R.string.cloud_access_key_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(provider.keyUrl)))
                }) { Text(stringResource(R.string.model_hub_get_key)) }
            }
        },
        confirmButton = {
            Button(enabled = key.isNotBlank(), onClick = { onSave(key) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
