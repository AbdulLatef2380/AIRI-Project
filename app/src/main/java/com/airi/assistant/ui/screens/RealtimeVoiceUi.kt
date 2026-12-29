package com.airi.assistant.ui.screens

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import com.airi.assistant.voice.LiveVoiceChoice
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** Live conversation docked under the chat, so spoken turns appear above it as messages. */
@Composable
internal fun RealtimeVoiceDock() {
    val context = LocalContext.current
    val ui by LiveVoiceService.realtime.collectAsStateWithLifecycle()
    val running = ui.phase != RealtimePhase.OFF
    val problem = ui.error?.let(RealtimeProblem::from)
    var captions by rememberSaveable { mutableStateOf(true) }
    var options by rememberSaveable { mutableStateOf(false) }
    if (!running && problem == null) return

    fun leave() {
        if (running) LiveVoiceService.stop(context) else LiveVoiceService.dismissError()
    }
    BackHandler(onBack = ::leave)

    Surface(
        Modifier.fillMaxWidth().padding(horizontal = AIRISpacing.md, vertical = 4.dp),
        shape = RoundedCornerShape(28.dp),
        color = AiriTheme.surface,
        border = BorderStroke(1.dp, Brush.horizontalGradient(listOf(AiriLive.copy(alpha = .7f), AiriTheme.outline)))
    ) {
        Column(Modifier.padding(AIRISpacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AiriHalo(ui.phase, ui.muted)
                Column(Modifier.weight(1f).padding(horizontal = AIRISpacing.md)) {
                    Text("AIRI", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = AiriTheme.onBackground) // i18n-ok: brand name
                    val status = when {
                        problem != null -> problemText(problem)
                        ui.phase == RealtimePhase.CONNECTING -> R.string.realtime_connecting
                        ui.phase == RealtimePhase.SPEAKING -> R.string.realtime_speaking_hint
                        ui.muted -> R.string.realtime_muted
                        else -> R.string.voice_service_notification_listening
                    }
                    Text(
                        stringResource(status), fontSize = 12.sp, color = AiriTheme.onSurfaceVariant,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                if (ui.connectedAtMs > 0L) ElapsedTime(ui.connectedAtMs)
            }

            val live = ui.transcript.ifBlank { ui.userText }
            if (captions && live.isNotBlank()) {
                Text(
                    live.takeLast(160), maxLines = 3, fontSize = 14.sp, lineHeight = 21.sp,
                    color = AiriTheme.onBackground, modifier = Modifier.padding(top = AIRISpacing.md)
                )
            }

            if (options && running) {
                val gemini = VoicePreferencesStore.current(context).cloudVoiceProvider.equals("GEMINI", true)
                val voices = if (gemini) listOf("Puck", "Kore", "Aoede", "Charon") else listOf("marin", "cedar", "alloy", "sage")
                var voice by remember { mutableStateOf(LiveVoiceChoice.get(context).ifBlank { voices.first() }) }
                Row(
                    Modifier.padding(top = AIRISpacing.md).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    voices.forEach { name ->
                        FilterChip(
                            selected = name == voice,
                            onClick = { voice = name; LiveVoiceChoice.set(context, name) },
                            label = { Text(name) }
                        )
                    }
                }
                Text(stringResource(R.string.realtime_voice_next), fontSize = 11.sp, color = AiriTheme.onSurfaceVariant)
            }

            Row(
                Modifier.fillMaxWidth().padding(top = AIRISpacing.md),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                if (running) {
                    DockButton(
                        if (ui.muted) Icons.Default.MicOff else Icons.Default.Mic,
                        if (ui.muted) R.string.realtime_unmute else R.string.realtime_mute,
                        active = ui.muted
                    ) { LiveVoiceService.toggleMute(context) }
                    DockButton(Icons.Default.Subtitles, R.string.realtime_captions, captions) { captions = !captions }
                    DockButton(Icons.Default.Tune, R.string.realtime_voice, options) { options = !options }
                } else if (problem?.canRetry == true) {
                    DockButton(Icons.Default.Refresh, R.string.realtime_retry) { LiveVoiceService.startRealtime(context) }
                }
                DockButton(
                    Icons.Default.Close,
                    if (running) R.string.realtime_end else R.string.realtime_close,
                    tint = AiriTheme.error, onClick = ::leave
                )
            }
        }
    }
}

@Composable
private fun DockButton(
    icon: ImageVector,
    label: Int,
    active: Boolean = false,
    tint: Color = AiriTheme.onBackground,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(52.dp).background(
            if (active) AiriLive.copy(alpha = .22f) else AiriTheme.background, CircleShape
        )
    ) { Icon(icon, contentDescription = stringResource(label), tint = tint) }
}

/** AIRI's mark: a core ringed by voice rays that follow whoever has the floor. */
@Composable
private fun AiriHalo(phase: RealtimePhase, muted: Boolean) {
    val level by LiveVoiceService.microphoneLevel.collectAsStateWithLifecycle()
    val turn by rememberInfiniteTransition(label = "halo").animateFloat(
        0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "wave"
    )
    val color = if (muted) AiriTheme.onSurfaceVariant else AiriLive
    Canvas(Modifier.size(64.dp)) {
        val core = size.minDimension * .2f
        drawCircle(Brush.radialGradient(listOf(Color.White, color), center, core * 1.4f), core)
        repeat(28) { i ->
            val angle = i * (2 * PI).toFloat() / 28
            val wave = (sin(angle * 3 + turn) + 1) / 2
            val energy = when {
                muted -> 0f
                phase == RealtimePhase.LISTENING -> level * (.5f + wave / 2)
                else -> wave * .7f
            }
            val from = core + 4.dp.toPx()
            val to = from + 3.dp.toPx() + energy.coerceIn(0f, 1f) * (size.minDimension / 2 - from - 3.dp.toPx())
            val dir = Offset(cos(angle), sin(angle))
            drawLine(color.copy(alpha = .45f + energy.coerceIn(0f, 1f) * .55f), center + dir * from, center + dir * to, 2.dp.toPx(), StrokeCap.Round)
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
