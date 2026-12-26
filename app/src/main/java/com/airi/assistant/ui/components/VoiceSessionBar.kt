package com.airi.assistant.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.airi.assistant.R
import com.airi.assistant.ui.screens.VoiceSessionState
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriLive
import com.airi.assistant.ui.theme.AiriTheme
import kotlinx.coroutines.flow.StateFlow

/**
 * The single in-chat voice surface, docked above the composer so messages stay
 * readable. The meter shows the real microphone level and only while listening.
 */
@Composable
internal fun VoiceSessionBar(
    state: VoiceSessionState,
    liveChat: Boolean,
    preparing: Boolean,
    interrupting: Boolean,
    partial: String,
    level: StateFlow<Float>,
    onEnd: () -> Unit,
) {
    val status = when {
        preparing -> R.string.voice_bar_preparing
        interrupting -> R.string.voice_interrupting
        state == VoiceSessionState.LISTENING -> R.string.voice_listening
        state == VoiceSessionState.SPEAKING -> R.string.voice_speaking
        state == VoiceSessionState.PROCESSING -> R.string.voice_processing
        else -> R.string.voice_bar_waiting_reply
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        shape = AIRIShapes.lg,
        color = AiriTheme.surface,
        border = BorderStroke(1.dp, AiriTheme.outline),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(status),
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AiriTheme.onSurface,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (partial.isNotBlank()) {
                        Text(
                            partial,
                            fontSize = 13.sp, color = AiriTheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TextButton(onClick = onEnd) {
                    Text(
                        stringResource(if (liveChat) R.string.voice_bar_end_chat else R.string.voice_bar_stop),
                        color = AiriTheme.onSurface,
                    )
                }
            }
            if (state == VoiceSessionState.LISTENING) MicLevel(level)
        }
    }
}

/** Collected here so frequent level updates redraw only the meter. */
@Composable
private fun MicLevel(level: StateFlow<Float>) {
    val value by level.collectAsStateWithLifecycle()
    LinearProgressIndicator(
        progress = { value },
        modifier = Modifier.fillMaxWidth().padding(end = 12.dp, bottom = 8.dp).height(2.dp),
        color = AiriLive,
        trackColor = AiriTheme.outline,
    )
}
