package com.airi.assistant.ui.screens

import com.airi.assistant.ui.components.rememberConfirmAction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.voice.tts.CloudSpeechSynthesizer
import com.airi.assistant.voice.tts.SpeechSynthesizer
import com.airi.assistant.voice.tts.local.LocalTts
import kotlinx.coroutines.delay

/** Download, enable and delete the on-device neural voice. */
@Composable
internal fun LocalVoiceCard() {
    val askConfirm = rememberConfirmAction()
    val context = LocalContext.current
    val download by LocalTts.download.collectAsState()
    var enabled by remember { mutableStateOf(LocalTts.isEnabled(context)) }
    // Deletion finishes in the background, so the installed flag is polled.
    val installed by produceState(LocalTts.store(context).isInstalled(), download) {
        while (true) {
            value = LocalTts.store(context).isInstalled()
            delay(500)
        }
    }

    val tester = remember {
        CloudSpeechSynthesizer(context, object : SpeechSynthesizer.Callbacks {
            override fun onUtteranceStart(utteranceId: String) = Unit
            override fun onUtteranceDone(utteranceId: String) = Unit
            override fun onUtteranceError(utteranceId: String) = Unit
        })
    }
    DisposableEffect(Unit) { onDispose { tester.shutdown() } }
    val sample = stringResource(R.string.voice_preview_text)

    SettingsSection(
        title = stringResource(R.string.local_voice_title),
        hint = stringResource(R.string.local_voice_description)
    ) {
            if (LocalTts.isSupported && installed) {
                SwitchRow(label = stringResource(R.string.voice_engine_use), checked = enabled, onChecked = {
                    enabled = it
                    LocalTts.setEnabled(context, it)
                })
            }
            val current = download
            when {
                !LocalTts.isSupported -> Text(
                    stringResource(R.string.local_voice_unsupported), fontSize = 12.sp, color = AiriTheme.onBackground
                )
                current is LocalTts.Download.Running -> {
                    LinearProgressIndicator(progress = { current.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    Text(
                        stringResource(R.string.local_voice_progress, current.percent),
                        fontSize = 12.sp, color = AiriTheme.onSurfaceVariant
                    )
                    TextButton(onClick = { LocalTts.cancelDownload() }) { Text(stringResource(R.string.local_voice_cancel)) }
                }
                installed -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (enabled) {
                        OutlinedButton(onClick = { tester.speak(sample, "local-preview", true) }) {
                            Text(stringResource(R.string.voice_preview_button))
                        }
                    }
                    TextButton(onClick = {
                        askConfirm(R.string.confirm_delete_voice_title, R.string.confirm_delete_voice_body) {
                            tester.stop()
                            enabled = false
                            LocalTts.delete(context)
                        }
                    }) { Text(stringResource(R.string.local_voice_delete)) }
                }
                else -> {
                    if (current is LocalTts.Download.Failed) {
                        Text(
                            stringResource(R.string.local_voice_failed, current.reason),
                            fontSize = 12.sp, color = AiriTheme.onBackground
                        )
                    }
                    OutlinedButton(onClick = { LocalTts.startDownload(context) }) {
                        Text(stringResource(R.string.local_voice_download))
                    }
                }
            }
    }
}
