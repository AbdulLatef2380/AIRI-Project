package com.airi.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.voice.tts.AzureSpeechRequest
import com.airi.assistant.voice.tts.CloudSpeechSynthesizer
import com.airi.assistant.voice.tts.CloudVoiceSettings
import com.airi.assistant.voice.tts.SpeechSynthesizer

/** Opt-in cloud voice: nothing is sent until the user accepts and saves. */
@Composable
internal fun CloudVoiceCard() {
    val context = LocalContext.current
    val stored = remember { CloudVoiceSettings.load(context) }
    var enabled by remember { mutableStateOf(stored.enabled) }
    var region by remember { mutableStateOf(stored.region) }
    var voice by remember { mutableStateOf(stored.arabicVoice) }
    var key by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(CloudVoiceSettings.apiKey(context) != null) }
    var askConsent by remember { mutableStateOf(false) }

    var failure by remember { mutableStateOf<String?>(null) }

    val tester = remember {
        CloudSpeechSynthesizer(context, object : SpeechSynthesizer.Callbacks {
            override fun onUtteranceStart(utteranceId: String) = Unit
            override fun onUtteranceDone(utteranceId: String) = Unit
            override fun onUtteranceError(utteranceId: String) = Unit
        }, onCloudFailure = { failure = it })
    }
    DisposableEffect(Unit) { onDispose { tester.shutdown() } }

    fun persist() {
        if (key.isNotBlank()) {
            CloudVoiceSettings.saveApiKey(context, key)
            key = ""
            hasKey = true
        }
        CloudVoiceSettings.save(context, CloudVoiceSettings.Config(enabled, region, voice))
    }

    SettingsSection(
        title = stringResource(R.string.cloud_voice_title),
        hint = stringResource(R.string.cloud_voice_description)
    ) {
            SwitchRow(label = stringResource(R.string.voice_engine_use), checked = enabled, onChecked = { wanted ->
                if (wanted) {
                    // Already covered by the cloud notice: no second dialog.
                    if (com.airi.assistant.execution.prefs.AttachmentCloudConsentPreferences(context).termsAccepted()) {
                        enabled = true
                        persist()
                    } else askConsent = true
                } else {
                    enabled = false
                    tester.stop()
                    persist()
                }
            })
            if (enabled) {
                if (CloudVoiceSettings.blockedByLocalOnly()) {
                    Text(stringResource(R.string.cloud_voice_local_only), fontSize = 12.sp, color = AiriTheme.onBackground)
                }
                OutlinedTextField(
                    value = region,
                    onValueChange = { region = it.trim().lowercase(java.util.Locale.ROOT) },
                    label = { Text(stringResource(R.string.cloud_voice_region)) },
                    isError = region.isNotEmpty() && !AzureSpeechRequest.isValidRegion(region),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = {
                        Text(stringResource(if (hasKey) R.string.cloud_voice_key_saved else R.string.cloud_voice_key))
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                AzureSpeechRequest.ARABIC_VOICES.forEach { name ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = voice == name, onClick = { voice = name })
                        Text(name, fontSize = 13.sp, color = AiriTheme.onBackground)
                    }
                }
                val sample = stringResource(R.string.voice_preview_text)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { persist() }) { Text(stringResource(R.string.save)) }
                    OutlinedButton(onClick = {
                        persist()
                        failure = null
                        tester.resetCooldown()
                        tester.speak(sample, "cloud-preview", true)
                    }) { Text(stringResource(R.string.voice_preview_button)) }
                }
                failure?.let {
                    Text(
                        stringResource(R.string.cloud_voice_test_failed, it),
                        fontSize = 12.sp, color = AiriTheme.onBackground
                    )
                }
                Text(stringResource(R.string.cloud_voice_fallback_hint), fontSize = 11.sp, color = AiriTheme.onSurfaceVariant)
            }
    }

    if (askConsent) {
        AlertDialog(
            onDismissRequest = { askConsent = false },
            title = { Text(stringResource(R.string.cloud_voice_consent_title)) },
            text = { Text(stringResource(R.string.cloud_voice_consent_message)) },
            confirmButton = {
                TextButton(onClick = {
                    askConsent = false
                    enabled = true
                    persist()
                }) { Text(stringResource(R.string.cloud_voice_consent_accept)) }
            },
            dismissButton = {
                TextButton(onClick = { askConsent = false }) { Text(stringResource(R.string.cloud_voice_consent_decline)) }
            }
        )
    }
}
