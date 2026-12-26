package com.airi.assistant.ui.screens

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.voice.VoiceLocalePolicy
import com.airi.assistant.voice.VoicePreferencesStore
import com.airi.assistant.voice.VoicePreferencesStore.PersonalityPreset
import kotlin.math.roundToInt

/** How replies sound. Every change is saved as it is made. */
@Composable
fun VoicePersonalizationScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val stored = remember { VoicePreferencesStore.load(context) }
    var pitch by remember { mutableFloatStateOf(stored.pitch) }
    var rate by remember { mutableFloatStateOf(stored.rate) }
    var selectedVoice by remember { mutableStateOf(stored.voiceName) }
    var preset by remember { mutableStateOf(stored.preset) }

    fun save() {
        val current = VoicePreferencesStore.current(context)
        VoicePreferencesStore.save(
            context = context,
            pitch = pitch,
            rate = rate,
            voiceName = selectedVoice,
            preset = preset,
            voiceEnabled = current.voiceEnabled,
            hotwordEnabled = current.hotwordEnabled
        )
    }

    // On-device voices for the app language. Network-only voices are never listed as offline.
    val voices = remember { mutableStateListOf<Voice>() }
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    var initialized by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    val appLocale = LocalConfiguration.current.locales[0]
    val previewText = stringResource(R.string.voice_preview_text)

    DisposableEffect(context, appLocale) {
        lateinit var engine: TextToSpeech
        engine = TextToSpeech(context) { status ->
            initialized = true
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                voices.clear()
                voices.addAll(
                    engine.voices.orEmpty()
                        .filter {
                            VoiceLocalePolicy.isOnDeviceVoiceFor(appLocale, it.locale, it.isNetworkConnectionRequired)
                        }
                        .sortedBy { it.name }
                )
            }
        }
        tts = engine
        onDispose {
            tts = null
            engine.shutdown()
        }
    }

    fun preview() {
        val engine = tts?.takeIf { ready } ?: return
        // Resets a previously previewed voice when "default" is selected again.
        engine.setLanguage(appLocale)
        VoicePreferencesStore.applyTo(engine, pitch, rate, selectedVoice, appLocale)
        engine.speak(previewText, TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    VoiceScaffold(stringResource(R.string.voice_reading_voice), onBack) {
        SettingsSection(title = stringResource(R.string.voice_delivery_title)) {
            ChoiceGrid<PersonalityPreset?>(
                options = PersonalityPreset.entries.map { it to stringResource(presetLabel(it)) },
                // No preset is highlighted once the sliders have been fine-tuned.
                selected = preset.takeIf { it.pitch == pitch && it.rate == rate },
                columns = 3,
                onSelect = { chosen ->
                    if (chosen != null) {
                        preset = chosen
                        pitch = chosen.pitch
                        rate = chosen.rate
                        save()
                    }
                }
            )
            ToneSlider(R.string.voice_speech_rate_title, rate, { rate = it }, ::save)
            ToneSlider(R.string.voice_pitch_title, pitch, { pitch = it }, ::save)
        }

        SettingsSection(title = stringResource(R.string.voice_device_voice_title)) {
            val message = when {
                !initialized -> R.string.voice_tts_initializing
                !ready -> R.string.voice_tts_unavailable
                voices.isEmpty() -> R.string.voice_no_offline_app_language
                else -> null
            }
            if (message != null) {
                Text(stringResource(message), fontSize = 13.sp, color = AiriTheme.onSurfaceVariant)
            } else {
                Column(Modifier.selectableGroup()) {
                    VoiceOption(
                        name = stringResource(R.string.voice_system_default),
                        detail = stringResource(R.string.voice_automatic_locale),
                        selected = selectedVoice.isBlank()
                    ) { selectedVoice = ""; save(); preview() }
                    // Engine voice IDs are not names, so number them and play each on tap.
                    voices.forEachIndexed { index, voice ->
                        VoiceOption(
                            name = stringResource(R.string.voice_device_voice_n, index + 1),
                            detail = voice.locale.getDisplayName(appLocale),
                            selected = selectedVoice == voice.name
                        ) { selectedVoice = voice.name; save(); preview() }
                    }
                }
            }
            OutlinedButton(onClick = ::preview, enabled = ready, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.voice_preview_button))
            }
        }

        LocalVoiceCard()
        CloudVoiceCard()
    }
}

@Composable
private fun ToneSlider(
    @androidx.annotation.StringRes title: Int,
    value: Float,
    onChange: (Float) -> Unit,
    onDone: () -> Unit
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            FieldLabel(title, null)
            Text(stringResource(R.string.voice_rate_multiplier, value), fontSize = 14.sp, color = AiriTheme.onSurface)
        }
        Slider(
            value = value,
            // Steps of 0.05 without drawing a tick for each one.
            onValueChange = { onChange((it * 20).roundToInt() / 20f) },
            onValueChangeFinished = onDone,
            valueRange = 0.5f..2.0f
        )
    }
}

@Composable
private fun VoiceOption(name: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 14.sp, color = AiriTheme.onSurface)
            Text(detail, fontSize = 12.sp, color = AiriTheme.onSurfaceVariant)
        }
        RadioButton(selected = selected, onClick = null)
    }
}

@androidx.annotation.StringRes
private fun presetLabel(preset: PersonalityPreset): Int = when (preset) {
    PersonalityPreset.STANDARD -> R.string.voice_preset_standard
    PersonalityPreset.CALM -> R.string.voice_preset_calm
    PersonalityPreset.ENERGETIC -> R.string.voice_preset_energetic
    PersonalityPreset.FORMAL -> R.string.voice_preset_formal
    PersonalityPreset.SERIOUS -> R.string.voice_preset_serious
    PersonalityPreset.PLAYFUL -> R.string.voice_preset_playful
}
