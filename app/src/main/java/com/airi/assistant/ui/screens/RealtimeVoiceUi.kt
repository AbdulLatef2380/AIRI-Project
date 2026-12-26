package com.airi.assistant.ui.screens

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriLive
import com.airi.assistant.execution.security.SecureApiKeyStore
import com.airi.assistant.ui.theme.AIRISpacing
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.voice.LiveVoiceService
import com.airi.assistant.voice.RealtimePhase
import com.airi.assistant.voice.RealtimeProblem
import com.airi.assistant.voice.RealtimeSetup
import com.airi.assistant.voice.VoicePreferencesStore
import kotlinx.coroutines.delay

/** Full-screen live conversation; visible while a session runs or has failed. */
@Composable
internal fun RealtimeVoiceScreen() {
    val context = LocalContext.current
    val ui by LiveVoiceService.realtime.collectAsStateWithLifecycle()
    val running = ui.phase != RealtimePhase.OFF
    val problem = ui.error?.let(RealtimeProblem::from)
    if (!running && problem == null) return

    fun leave() {
        if (running) LiveVoiceService.stop(context) else LiveVoiceService.dismissError()
    }

    Dialog(
        // System back ends the conversation; there are no outside taps on a full screen.
        onDismissRequest = ::leave,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.fillMaxSize(), color = AiriTheme.background) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(AIRISpacing.xxl),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    stringResource(R.string.realtime_title),
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onBackground
                )
                if (ui.connectedAtMs > 0L) ElapsedTime(ui.connectedAtMs)

                Spacer(Modifier.weight(1f))

                val status = when {
                    problem != null -> problemText(problem)
                    ui.phase == RealtimePhase.CONNECTING -> R.string.realtime_connecting
                    ui.phase == RealtimePhase.SPEAKING -> R.string.realtime_speaking_hint
                    ui.muted -> R.string.realtime_muted
                    else -> R.string.voice_service_notification_listening
                }
                Text(
                    stringResource(status),
                    fontSize = 18.sp, textAlign = TextAlign.Center, color = AiriTheme.onBackground,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )

                Spacer(Modifier.height(AIRISpacing.lg))
                VoiceActivityLine(ui.phase, ui.muted, failed = problem != null)

                // Newest words stay in view as the reply grows.
                val scroll = rememberScrollState()
                LaunchedEffect(ui.transcript, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
                Box(Modifier.fillMaxWidth().weight(2f).padding(top = AIRISpacing.md)) {
                    Text(
                        ui.transcript,
                        fontSize = 14.sp, lineHeight = 22.sp, textAlign = TextAlign.Center,
                        color = AiriTheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().verticalScroll(scroll)
                    )
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = AIRISpacing.lg),
                    horizontalArrangement = Arrangement.spacedBy(AIRISpacing.md)
                ) {
                    val button = Modifier.weight(1f).heightIn(min = 56.dp)
                    if (running) {
                        OutlinedButton(
                            onClick = { LiveVoiceService.toggleMute(context) },
                            enabled = ui.phase != RealtimePhase.CONNECTING,
                            modifier = button
                        ) {
                            Text(stringResource(if (ui.muted) R.string.realtime_unmute else R.string.realtime_mute))
                        }
                        Button(
                            onClick = ::leave,
                            colors = ButtonDefaults.buttonColors(containerColor = AiriTheme.error),
                            modifier = button
                        ) { Text(stringResource(R.string.realtime_end)) }
                    } else {
                        OutlinedButton(onClick = ::leave, modifier = button) {
                            Text(stringResource(R.string.realtime_close))
                        }
                        if (problem?.canRetry == true) {
                            Button(onClick = { LiveVoiceService.startRealtime(context) }, modifier = button) {
                                Text(stringResource(R.string.realtime_retry))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun problemText(problem: RealtimeProblem): Int = when (problem) {
    RealtimeProblem.MICROPHONE -> R.string.realtime_problem_microphone
    RealtimeProblem.KEY_REJECTED -> R.string.realtime_problem_key
    RealtimeProblem.QUOTA -> R.string.realtime_problem_quota
    RealtimeProblem.NETWORK -> R.string.realtime_problem_network
    RealtimeProblem.INTERRUPTED -> R.string.realtime_problem_interrupted
    RealtimeProblem.SETUP -> R.string.realtime_problem_setup
    RealtimeProblem.UNKNOWN -> R.string.realtime_problem_unknown
}

/** Shown because cloud minutes are billed. */
@Composable
private fun ElapsedTime(sinceMs: Long) {
    val seconds by produceState(0L, sinceMs) {
        while (true) {
            value = (SystemClock.elapsedRealtime() - sinceMs) / 1_000
            delay(1_000)
        }
    }
    Text(DateUtils.formatElapsedTime(seconds), fontSize = 13.sp, color = AiriTheme.onSurfaceVariant)
}

/**
 * A level line that says who has the floor: it follows the real microphone while
 * listening, is indeterminate while connecting or speaking, and rests otherwise.
 */
@Composable
private fun VoiceActivityLine(phase: RealtimePhase, muted: Boolean, failed: Boolean) {
    val level by LiveVoiceService.microphoneLevel.collectAsStateWithLifecycle()
    val line = Modifier.fillMaxWidth().height(2.dp)
    when {
        !failed && (phase == RealtimePhase.CONNECTING || phase == RealtimePhase.SPEAKING) ->
            LinearProgressIndicator(modifier = line, color = AiriLive, trackColor = AiriTheme.outline)
        else -> LinearProgressIndicator(
            progress = { if (failed || muted) 0f else level },
            modifier = line,
            color = AiriLive,
            trackColor = AiriTheme.outline
        )
    }
}

/** Picks what the voice-chat button uses. Choosing a cloud provider requires consent. */
@Composable
internal fun RealtimeProviderCard() {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(VoicePreferencesStore.current(context).cloudVoiceProvider) }
    var pending by remember { mutableStateOf<String?>(null) }

    fun save(id: String) {
        VoicePreferencesStore.updateFlags(context, cloudVoiceProvider = id)
        selected = id
    }

    SettingsSection(
        title = stringResource(R.string.realtime_title),
        hint = stringResource(R.string.realtime_description)
    ) {
            listOf("LOCAL", "GEMINI", "OPENAI").forEach { id ->
                val checked = selected.equals(id, ignoreCase = true)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(selected = checked, role = Role.RadioButton) {
                            if (id == "LOCAL") save(id) else if (!checked) pending = id
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = checked, onClick = null)
                    Column(Modifier.padding(start = AIRISpacing.md)) {
                        Text(
                            when (id) {
                                "GEMINI" -> "Gemini Live"
                                "OPENAI" -> "OpenAI Realtime"
                                else -> stringResource(R.string.realtime_on_device)
                            },
                            fontSize = 14.sp, color = AiriTheme.onBackground
                        )
                        Text(
                            stringResource(
                                if (id == "LOCAL") R.string.realtime_local_hint else R.string.realtime_cloud_hint
                            ),
                            fontSize = 12.sp, color = AiriTheme.onSurfaceVariant
                        )
                    }
                }
            }
            val provider = RealtimeSetup.cloudProvider(selected)
            if (provider != null && !SecureApiKeyStore(context).hasKey(provider)) {
                Text(
                    stringResource(
                        if (selected.equals("OPENAI", ignoreCase = true)) R.string.voice_openai_key_required
                        else R.string.voice_gemini_key_required
                    ),
                    fontSize = 12.sp, color = AiriTheme.onBackground
                )
            }
    }

    pending?.let { id ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.realtime_title)) },
            text = { Text(stringResource(R.string.realtime_consent)) },
            confirmButton = {
                TextButton(onClick = {
                    save(id)
                    pending = null
                }) { Text(stringResource(R.string.cloud_voice_consent_accept)) }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cloud_voice_consent_decline)) }
            }
        )
    }
}
