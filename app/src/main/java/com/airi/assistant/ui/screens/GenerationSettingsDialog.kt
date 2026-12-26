package com.airi.assistant.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.airi.assistant.R
import com.airi.assistant.ai.ModelType
import com.airi.assistant.ai.SamplingPreferences
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.viewmodel.ChatViewModel
import com.airi.assistant.ui.viewmodel.ModelUiState
import java.util.Locale
import kotlin.math.roundToInt

/** Full-screen editor. Nothing is applied until Save, so closing really cancels. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedGenerationSettingsDialog(
    viewModel: ChatViewModel,
    state: ModelUiState,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val temperature by viewModel.temperature.collectAsState()
    val maxTokens by viewModel.maxTokens.collectAsState()
    val systemPrompt by viewModel.systemPrompt.collectAsState()
    val performanceMode by viewModel.performanceMode.collectAsState()

    val activeModel = state.availableModels.firstOrNull { it.id == state.selectedModelId }
    val maxContext = activeModel?.contextSize?.takeIf { it > 0 } ?: 4096
    val contextOptions = listOf(2048, 4096, 8192, 16384, 32768).filter { it <= maxContext }
        .ifEmpty { listOf(maxContext) }
    val initialContext = remember {
        (SamplingPreferences.contextSize(context) ?: performanceMode.nCtx).coerceAtMost(maxContext)
    }

    var draftTemperature by remember { mutableStateOf(temperature) }
    var draftMaxTokens by remember { mutableStateOf(maxTokens) }
    var draftContext by remember { mutableStateOf(initialContext) }
    var draft by remember { mutableStateOf(SamplingPreferences.read(context)) }
    var draftPrompt by remember { mutableStateOf(systemPrompt) }
    var confirmReset by remember { mutableStateOf(false) }

    fun save() {
        // Write only what changed: an untouched value must not become an override.
        if (draftTemperature != temperature) viewModel.setTemperature(draftTemperature)
        if (draftMaxTokens != maxTokens) viewModel.setMaxTokens(draftMaxTokens)
        SamplingPreferences.write(context, draft)
        if (draftContext != initialContext) viewModel.setContextSize(draftContext)
        if (draftPrompt != systemPrompt) viewModel.setSystemPrompt(draftPrompt)
        onDismiss()
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = AiriTheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = AiriTheme.background),
                    title = {
                        Text(stringResource(R.string.generation_settings), fontWeight = FontWeight.Bold, color = AiriTheme.onBackground)
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.close), tint = AiriTheme.onBackground)
                        }
                    },
                    actions = {
                        TextButton(onClick = { confirmReset = true }) {
                            Text(stringResource(R.string.gen_reset), color = AiriTheme.onSurfaceVariant)
                        }
                    },
                )
            },
            bottomBar = {
                Button(
                    onClick = ::save,
                    modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 52.dp),
                    shape = AIRIShapes.md,
                    colors = ButtonDefaults.buttonColors(containerColor = AiriTheme.onSurface, contentColor = AiriTheme.surface),
                ) {
                    Text(stringResource(R.string.save), fontWeight = FontWeight.Bold)
                }
            },
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                SettingsSection(title = stringResource(R.string.gen_section_reply)) {
                    ValueSlider(
                        R.string.temperature, R.string.gen_help_temperature,
                        draftTemperature, 0.1f..1.0f, 0.1f, "%.1f",
                    ) { draftTemperature = it }
                    ValueSlider(
                        R.string.max_tokens, R.string.gen_help_max_tokens,
                        draftMaxTokens.toFloat(), 64f..2048f, 64f, "%.0f",
                    ) { draftMaxTokens = it.roundToInt() }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.context_size), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onSurface)
                        ChoiceGrid(
                            contextOptions.map { it to "${it / 1024}K" },
                            draftContext,
                            columns = 3,
                        ) { draftContext = it }
                        Help(
                            if (activeModel?.type == ModelType.GEMMA) R.string.gemma_context_warning
                            else R.string.gen_help_context
                        )
                    }
                }

                SettingsSection(
                    title = stringResource(R.string.gen_section_sampling),
                    hint = stringResource(R.string.gen_local_only),
                ) {
                    ValueSlider(R.string.top_k, R.string.gen_help_top_k, draft.topK.toFloat(), 1f..100f, 1f, "%.0f") {
                        draft = draft.copy(topK = it.roundToInt())
                    }
                    ValueSlider(R.string.top_p, R.string.gen_help_top_p, draft.topP, 0.1f..1.0f, 0.05f, "%.2f") {
                        draft = draft.copy(topP = it)
                    }
                    ValueSlider(R.string.min_p, R.string.gen_help_min_p, draft.minP, 0f..0.5f, 0.05f, "%.2f") {
                        draft = draft.copy(minP = it)
                    }
                }

                SettingsSection(title = stringResource(R.string.gen_section_repetition)) {
                    ValueSlider(R.string.repeat_penalty, R.string.gen_help_repeat, draft.repeatPenalty, 1f..1.5f, 0.05f, "%.2f") {
                        draft = draft.copy(repeatPenalty = it)
                    }
                    ValueSlider(R.string.penalty_last_n, R.string.gen_help_last_n, draft.penaltyLastN.toFloat(), 0f..256f, 16f, "%.0f") {
                        draft = draft.copy(penaltyLastN = it.roundToInt())
                    }
                    ValueSlider(R.string.presence_penalty, R.string.gen_help_presence, draft.presencePenalty, 0f..2f, 0.25f, "%.2f") {
                        draft = draft.copy(presencePenalty = it)
                    }
                    ValueSlider(R.string.frequency_penalty, R.string.gen_help_frequency, draft.frequencyPenalty, 0f..2f, 0.25f, "%.2f") {
                        draft = draft.copy(frequencyPenalty = it)
                    }
                }

                SettingsSection(title = stringResource(R.string.system_prompt)) {
                    OutlinedTextField(
                        value = draftPrompt,
                        onValueChange = { draftPrompt = it },
                        placeholder = { Text(stringResource(R.string.leave_empty_airi_default), fontSize = 13.sp) },
                        minLines = 3,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                        shape = AIRIShapes.md,
                    )
                }
            }
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = AiriTheme.surface,
            title = { Text(stringResource(R.string.gen_reset)) },
            text = { Text(stringResource(R.string.gen_reset_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    viewModel.resetGenerationSettings()
                    onDismiss()
                }) { Text(stringResource(R.string.settings_reset_confirm), color = AiriTheme.onSurface) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) {
                    Text(stringResource(R.string.cancel), color = AiriTheme.onSurfaceVariant)
                }
            },
        )
    }
}

@Composable
private fun Help(textRes: Int) {
    Text(stringResource(textRes), fontSize = 12.sp, lineHeight = 17.sp, color = AiriTheme.onSurfaceVariant)
}

/** Label, current value, a tick-free neutral slider and one line saying what it changes. */
@Composable
private fun ValueSlider(
    titleRes: Int,
    helpRes: Int,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    format: String,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(titleRes),
                modifier = Modifier.weight(1f),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = AiriTheme.onSurface,
            )
            Surface(shape = AIRIShapes.sm, color = AiriTheme.surfaceVariant) {
                Text(
                    String.format(Locale.US, format, value),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AiriTheme.onSurface,
                )
            }
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = { raw ->
                val snapped = range.start + ((raw - range.start) / step).roundToInt() * step
                onChange(snapped.coerceIn(range.start, range.endInclusive))
            },
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = AiriTheme.onSurface,
                activeTrackColor = AiriTheme.onSurface,
                inactiveTrackColor = AiriTheme.outline,
            ),
        )
        Help(helpRes)
    }
}
