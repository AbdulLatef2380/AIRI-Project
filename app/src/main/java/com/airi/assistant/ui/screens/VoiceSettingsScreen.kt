package com.airi.assistant.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.core.ServiceLocator
import com.airi.assistant.ui.components.OnResumeEffect
import com.airi.assistant.ui.components.rememberConfirmAction
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.SemanticError
import com.airi.assistant.voice.HotwordService
import com.airi.assistant.voice.PorcupineEngine
import com.airi.assistant.voice.RealtimeSetup
import com.airi.assistant.voice.VoiceCapabilityPolicy
import com.airi.assistant.voice.VoiceExperiencePolicy
import com.airi.assistant.voice.VoiceFeedbackPlayer
import com.airi.assistant.voice.VoicePreferencesStore
import com.airi.assistant.voice.VoskModelManager
import com.airi.assistant.voice.WakeWordSensitivityPolicy
import com.airi.assistant.voice.realtime.RealtimeGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything about voice, ordered by what has to work first. */
@Composable
fun VoiceSettingsScreen(
    onBack: () -> Unit,
    onNavigateToPersonalization: () -> Unit = {},
    onNavigateToHealth: () -> Unit = {}
) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val prefs by VoicePreferencesStore.snapshotFlow.collectAsStateWithLifecycle()
    val voice = prefs ?: remember { VoicePreferencesStore.load(context) }
    val installed by VoskModelManager.installed.collectAsStateWithLifecycle()
    val activeId by VoskModelManager.activeModelId.collectAsStateWithLifecycle()

    var resumes by remember { mutableIntStateOf(0) }
    OnResumeEffect { resumes++ }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { VoskModelManager.init(context) } }

    val micGranted = remember(resumes) {
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    var porcupine by remember { mutableStateOf(PorcupineEngine.status(context)) }
    val wakeReady = remember(resumes, porcupine) { HotwordService.engineReady(context) }

    val microphonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        resumes++
        if (granted) HotwordService.resumeIfEnabled(context)
        else VoicePreferencesStore.updateFlags(context, hotwordEnabled = false)
    }

    VoiceScaffold(stringResource(R.string.voice_settings_title), onBack, snackbar) {
        val realtime = remember(resumes, voice.cloudVoiceProvider) {
            RealtimeSetup.decision(context) == RealtimeGate.Decision.REALTIME
        }
        val capability = VoiceCapabilityPolicy.snapshot(
            wakeWordConfigured = wakeReady,
            activeSpeechModelReady = activeId != null && installed.any { it.id == activeId },
            microphoneGranted = micGranted,
            textToSpeechReady = true,
            realtimeTransportReady = realtime
        )

        SettingsSection(title = stringResource(R.string.voice_ready_section)) {
            ReadinessRow(
                label = stringResource(R.string.voice_ready_mic),
                status = stringResource(if (micGranted) R.string.voice_status_ready else R.string.voice_state_needs_mic),
                ok = micGranted
            ) {
                if (!micGranted) {
                    TextButton(onClick = { microphonePermission.launch(Manifest.permission.RECORD_AUDIO) }) {
                        Text(stringResource(R.string.voice_allow))
                    }
                }
            }
            ReadinessRow(
                label = stringResource(R.string.voice_ready_stt),
                status = stringResource(
                    if (capability.speechRecognitionReady) R.string.voice_status_ready
                    else R.string.voice_state_needs_model
                ),
                ok = capability.speechRecognitionReady
            )
            val chatReady = capability.liveDuplexReady ||
                (capability.speechRecognitionReady && capability.voiceActivityDetectionReady)
            ReadinessRow(
                label = stringResource(R.string.voice_ready_chat),
                status = stringResource(
                    when {
                        capability.liveDuplexReady -> R.string.voice_state_cloud
                        chatReady -> R.string.voice_state_on_device
                        else -> R.string.voice_status_unavailable
                    }
                ),
                ok = chatReady
            )
        }

        SpeechModelSection(installed, activeId, snackbar)

        SettingsSection(title = stringResource(R.string.voice_replies_title)) {
            SwitchRow(
                label = stringResource(R.string.voice_read_aloud),
                description = stringResource(R.string.voice_read_aloud_desc),
                checked = voice.voiceEnabled,
                onChecked = { VoicePreferencesStore.updateFlags(context, voiceEnabled = it) }
            )
            HorizontalDivider(color = AiriTheme.outline)
            FieldLabel(R.string.voice_response_style_title, R.string.voice_response_style_description)
            ChoiceGrid(
                options = VoiceExperiencePolicy.ResponseStyle.entries.map { it to stringResource(responseStyleLabel(it)) },
                selected = voice.responseStyle,
                columns = 3,
                onSelect = { VoicePreferencesStore.updateFlags(context, responseStyle = it) }
            )
            FieldLabel(R.string.voice_alert_sounds_title, R.string.voice_alert_sounds_description)
            ChoiceGrid(
                options = VoiceExperiencePolicy.AlertSounds.entries.map { it to stringResource(alertSoundsLabel(it)) },
                selected = voice.alertSounds,
                columns = 3,
                onSelect = {
                    VoicePreferencesStore.updateFlags(context, alertSounds = it)
                    VoiceFeedbackPlayer.playReady(context)
                }
            )
            HorizontalDivider(color = AiriTheme.outline)
            SettingsNavigationRow(
                label = stringResource(R.string.voice_reading_voice),
                sublabel = stringResource(R.string.voice_reading_voice_desc),
                onClick = onNavigateToPersonalization
            )
        }

        RealtimeProviderCard()

        SettingsSection(title = stringResource(R.string.voice_wake_word_title)) {
            SwitchRow(
                label = stringResource(R.string.voice_ok_airi_title),
                description = stringResource(
                    if (wakeReady) R.string.voice_ok_airi_description else R.string.voice_wake_unavailable
                ),
                checked = voice.hotwordEnabled && wakeReady,
                enabled = wakeReady,
                onChecked = { enabled ->
                    VoicePreferencesStore.updateFlags(context, hotwordEnabled = enabled)
                    when {
                        !enabled -> HotwordService.stop(context)
                        micGranted -> HotwordService.resumeIfEnabled(context)
                        else -> microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            )
            if (wakeReady) {
                Text(stringResource(R.string.voice_wake_background_hint), fontSize = 12.sp, color = AiriTheme.onSurfaceVariant)
                WakeSensitivity(voice.wakeWordSensitivity)
            }
            // The legacy engine needs its keyword file in the build; a key alone does nothing.
            if (porcupine.ppnPresent) {
                PorcupineKey(porcupine.accessKeyPresent) { porcupine = PorcupineEngine.status(context) }
            }
        }

        DefaultAssistantSection(activity = context.findActivity())

        SettingsSection(title = stringResource(R.string.voice_health_title)) {
            SettingsNavigationRow(
                label = stringResource(R.string.voice_health_title),
                sublabel = stringResource(R.string.voice_health_summary),
                onClick = onNavigateToHealth
            )
        }
    }
}

@Composable
private fun SpeechModelSection(
    installed: List<VoskModelManager.Installed>,
    activeId: String?,
    snackbar: SnackbarHostState
) {
    val context = LocalContext.current
    val askConfirm = rememberConfirmAction()
    val download by VoskModelManager.download.collectAsStateWithLifecycle()
    var failedId by rememberSaveableString()
    val installedMessage = stringResource(R.string.vosk_install_success)
    val language = LocalConfiguration.current.locales[0].language
    // The app language comes first, so an Arabic user is not offered English only.
    val presets = remember(language) {
        VoskModelManager.PRESETS.sortedByDescending { it.locale.startsWith(language) }
    }

    SettingsSection(
        title = stringResource(R.string.voice_models_title),
        hint = stringResource(R.string.voice_models_hint)
    ) {
        presets.forEachIndexed { index, preset ->
            if (index > 0) HorizontalDivider(color = AiriTheme.outline)
            val present = installed.any { it.id == preset.id }
            val running = download?.takeIf { it.modelId == preset.id }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(modelName(preset.id)), fontSize = 14.sp, color = AiriTheme.onSurface)
                    Text(
                        stringResource(R.string.voice_model_size, preset.sizeMb),
                        fontSize = 12.sp, color = AiriTheme.onSurfaceVariant
                    )
                }
                when {
                    running != null -> TextButton(onClick = VoskModelManager::cancelDownload) {
                        Text(stringResource(R.string.cancel))
                    }
                    present -> {
                        if (preset.id == activeId) {
                            Text(
                                stringResource(R.string.voice_model_in_use),
                                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onSurface
                            )
                        } else {
                            TextButton(onClick = { VoskModelManager.setActive(context, preset.id) }) {
                                Text(stringResource(R.string.voice_activate))
                            }
                        }
                        TextButton(onClick = {
                            askConfirm(R.string.confirm_delete_voice_title, R.string.confirm_delete_voice_body) {
                                VoskModelManager.delete(context, preset.id)
                            }
                        }) { Text(stringResource(R.string.local_voice_delete), color = AiriTheme.onSurfaceVariant) }
                    }
                    else -> OutlinedButton(
                        enabled = download == null,
                        onClick = {
                            failedId = ""
                            val app = context.applicationContext
                            // Application scope: leaving the screen must not abort a large download.
                            ServiceLocator.applicationScope.launch {
                                val result = VoskModelManager.downloadAndInstall(context = app, preset = preset)
                                withContext(Dispatchers.Main) {
                                    when (result) {
                                        is VoskModelManager.DownloadResult.Ok -> {
                                            VoskModelManager.setActive(app, preset.id)
                                            snackbar.showSnackbar(installedMessage)
                                        }
                                        is VoskModelManager.DownloadResult.Failed ->
                                            if (!result.cancelled) failedId = preset.id
                                    }
                                }
                            }
                        }
                    ) { Text(stringResource(R.string.voice_model_download)) }
                }
            }
            if (running != null) {
                LinearProgressIndicator(progress = { running.percent / 100f }, modifier = Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.vosk_downloading_progress, running.percent),
                    fontSize = 12.sp, color = AiriTheme.onSurfaceVariant
                )
            }
            if (failedId == preset.id) {
                Text(stringResource(R.string.vosk_download_failed_generic), fontSize = 12.sp, color = SemanticError)
            }
        }
    }
}

@Composable
private fun rememberSaveableString() =
    androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }

@androidx.annotation.StringRes
private fun modelName(id: String): Int = when (id) {
    "vosk-model-ar-mgb2-0.4" -> R.string.voice_model_arabic
    "vosk-model-en-us-0.22" -> R.string.voice_model_english_large
    else -> R.string.voice_model_english_small
}

@Composable
private fun WakeSensitivity(saved: Float) {
    val context = LocalContext.current
    var value by remember(saved) { mutableFloatStateOf(saved) }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            FieldLabel(R.string.voice_wake_sensitivity_title, null)
            Text("${(value * 100).toInt()}%", fontSize = 14.sp, color = AiriTheme.onSurface)
        }
        Slider(
            value = value,
            onValueChange = { value = WakeWordSensitivityPolicy.clamp(it) },
            onValueChangeFinished = {
                VoicePreferencesStore.updateFlags(context, wakeWordSensitivity = value)
                // The engine reads sensitivity when it starts.
                HotwordService.stop(context)
                HotwordService.resumeIfEnabled(context)
            },
            valueRange = WakeWordSensitivityPolicy.MIN..WakeWordSensitivityPolicy.MAX
        )
        Text(
            stringResource(R.string.voice_wake_sensitivity_description),
            fontSize = 12.sp, color = AiriTheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PorcupineKey(saved: Boolean, onChanged: () -> Unit) {
    val context = LocalContext.current
    val askConfirm = rememberConfirmAction()
    var input by remember { mutableStateOf("") }
    if (saved) {
        SettingsActionRow(label = stringResource(R.string.voice_clear_access_key), destructive = true) {
            askConfirm(R.string.confirm_clear_key_title, R.string.confirm_clear_key_body) {
                PorcupineEngine.setRuntimeAccessKey(context, null)
                onChanged()
            }
        }
    } else {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text(stringResource(R.string.voice_access_key_label)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            enabled = input.isNotBlank(),
            onClick = {
                PorcupineEngine.setRuntimeAccessKey(context, input)
                input = ""
                onChanged()
            }
        ) { Text(stringResource(R.string.voice_save_access_key)) }
    }
}

@androidx.annotation.StringRes
private fun responseStyleLabel(style: VoiceExperiencePolicy.ResponseStyle): Int = when (style) {
    VoiceExperiencePolicy.ResponseStyle.CONCISE -> R.string.voice_response_style_concise
    VoiceExperiencePolicy.ResponseStyle.BALANCED -> R.string.voice_response_style_balanced
    VoiceExperiencePolicy.ResponseStyle.DETAILED -> R.string.voice_response_style_detailed
}

@androidx.annotation.StringRes
private fun alertSoundsLabel(sounds: VoiceExperiencePolicy.AlertSounds): Int = when (sounds) {
    VoiceExperiencePolicy.AlertSounds.OFF -> R.string.voice_alert_sounds_off
    VoiceExperiencePolicy.AlertSounds.SUBTLE -> R.string.voice_alert_sounds_subtle
    VoiceExperiencePolicy.AlertSounds.DISTINCT -> R.string.voice_alert_sounds_distinct
}
