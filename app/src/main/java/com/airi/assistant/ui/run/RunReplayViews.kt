package com.airi.assistant.ui.run

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** Transport bar of the whole-run replay. Read-only: it moves a cursor over recorded rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RunReplayBar(
    state: RunReplayState,
    feed: List<FeedItem>,
    runStartMs: Long,
    onChange: (RunReplayState) -> Unit,
    onClose: () -> Unit,
) {
    val total = feed.size
    val current = RunReplay.clamp(state, total)
    LaunchedEffect(current.playing, current.position, current.speed, total) {
        if (current.playing && current.position < total - 1) {
            delay(
                RunReplay.delayMs(
                    feed[current.position].timestampMs, feed[current.position + 1].timestampMs, current.speed,
                )
            )
            onChange(RunReplay.advance(current, total))
        }
    }
    Surface(color = AiriTheme.surface, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 4.dp)) {
            if (total > 1) {
                Slider(
                    value = current.position.toFloat(),
                    onValueChange = { onChange(RunReplay.seek(current, it.roundToInt(), total)) },
                    valueRange = 0f..(total - 1).toFloat(),
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = { onChange(RunReplay.seek(current, current.position - 1, total)) }, enabled = current.position > 0) {
                    Icon(Icons.Outlined.SkipPrevious, contentDescription = stringResource(R.string.run_replay_previous))
                }
                IconButton(onClick = { onChange(RunReplay.togglePlay(current, total)) }, enabled = total > 1) {
                    Icon(
                        if (current.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = stringResource(if (current.playing) R.string.run_replay_pause else R.string.run_replay_play),
                    )
                }
                IconButton(onClick = { onChange(RunReplay.seek(current, current.position + 1, total)) }, enabled = current.position < total - 1) {
                    Icon(Icons.Outlined.SkipNext, contentDescription = stringResource(R.string.run_replay_next))
                }
                TextButton(onClick = { onChange(RunReplay.cycleSpeed(current)) }) {
                    Text(stringResource(R.string.run_replay_speed, current.speed), fontSize = 13.sp)
                }
                val offset = feed.getOrNull(current.position)?.let { RunReplay.offsetMs(it.timestampMs, runStartMs) }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(R.string.run_replay_position, (current.position + 1).coerceAtMost(total), total),
                        color = AiriTheme.onBackground, fontSize = 12.sp,
                    )
                    if (offset != null) {
                        Text(
                            DateUtils.formatElapsedTime(offset / 1000L),
                            color = AiriTheme.outline, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        )
                    }
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.run_replay_close))
                }
            }
        }
    }
}
