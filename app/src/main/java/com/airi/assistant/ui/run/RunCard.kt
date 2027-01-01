package com.airi.assistant.ui.run

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.PriorityHigh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.trace.traceCardSurface
import com.airi.assistant.ui.trace.traceFailureColor
import com.airi.assistant.ui.trace.traceSuccessColor
import com.airi.assistant.ui.trace.traceWarningColor
import kotlinx.coroutines.delay

/**
 * Part 5 §1: the run card shown under an assistant message in the chat. It replaces the old
 * "Agent · N" badge, shows the real step count and opens the full run screen. The host decides
 * whether to show it: [buildRunCardModel] returns null for a conversation without tools.
 */
@Composable
fun RunCard(model: RunCardModel, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val shape = AIRIShapes.md
    val okColor = traceSuccessColor()
    val errColor = traceFailureColor()
    val statusColor = when (model.status) {
        RunCardStatus.RUNNING -> AiriTheme.onSurfaceVariant
        RunCardStatus.COMPLETED -> okColor
        RunCardStatus.PARTIAL -> traceWarningColor()
        RunCardStatus.FAILED -> errColor
    }
    val statusText = stringResource(
        when (model.status) {
            RunCardStatus.RUNNING -> R.string.run_status_running
            RunCardStatus.COMPLETED -> R.string.run_status_completed
            RunCardStatus.PARTIAL -> R.string.activity_run_partial
            RunCardStatus.FAILED -> R.string.run_status_failed
        }
    )
    // Live timer only while running; a finished run shows its recorded duration instead.
    val elapsedMs by produceState(
        initialValue = model.elapsedMs ?: (System.currentTimeMillis() - model.startedAtMs).coerceAtLeast(0L),
        model.runId, model.status,
    ) {
        if (model.status == RunCardStatus.RUNNING) {
            while (true) {
                value = (System.currentTimeMillis() - model.startedAtMs).coerceAtLeast(0L)
                delay(1_000)
            }
        } else {
            value = model.elapsedMs ?: 0L
        }
    }
    val timer = DateUtils.formatElapsedTime((elapsedMs / 1000L).coerceAtLeast(0L))
    val steps = pluralStringResource(R.plurals.run_card_steps, model.stepCount, model.stepCount)
    val description = stringResource(R.string.run_card_cd, model.title, "$statusText, $steps")

    // A card while it runs; once finished, one quiet closing line under the reply.
    val running = model.status == RunCardStatus.RUNNING
    val surface = if (running) {
        Modifier.background(traceCardSurface()).border(0.5.dp, AiriTheme.onSurface.copy(alpha = 0.10f), shape)
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .then(surface)
            .clickable(onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = if (running) 12.dp else 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val mark = when (model.status) {
            RunCardStatus.RUNNING -> Icons.Outlined.AutoAwesome
            RunCardStatus.COMPLETED -> Icons.Outlined.Check
            RunCardStatus.PARTIAL, RunCardStatus.FAILED -> Icons.Outlined.PriorityHigh
        }
        Icon(mark, null, tint = statusColor, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (running) {
                Text(
                    model.title, color = AiriTheme.onBackground, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (model.status == RunCardStatus.RUNNING) {
                    CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.5.dp, color = AiriTheme.onSurface)
                }
                Text(statusText, color = statusColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(steps, color = AiriTheme.onSurfaceVariant, fontSize = 12.sp)
                if (elapsedMs > 0L || model.status == RunCardStatus.RUNNING) {
                    Text(timer, color = AiriTheme.outline, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.run_card_open), color = AiriTheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}
