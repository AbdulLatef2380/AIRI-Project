package com.airi.assistant.ui.activity

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.trace.traceFailureColor
import kotlinx.coroutines.delay

/** A step this long gets its own card, so a wait is visible even with its group folded. */
internal const val LONG_TASK_MS = 30_000L

internal fun isLongTask(step: ActivityStep, nowMs: Long, waitedMs: Long = 0L): Boolean {
    if (step.kind != StepKind.COMMAND && step.kind != StepKind.TOOL && step.kind != StepKind.CONNECTOR) return false
    val elapsed = step.durationMs
        ?: if (step.state == StepState.RUNNING && step.startedAtMs > 0L) nowMs - step.startedAtMs - waitedMs else 0L
    return elapsed >= LONG_TASK_MS
}

@Composable
internal fun LongTaskCard(step: ActivityStep, title: String, output: String, nowMs: Long, waitedMs: Long, onOpen: () -> Unit) {
    val colors = traceColors()
    var open by rememberSaveable(step.id) { mutableStateOf(false) }
    val elapsed = (step.durationMs ?: (nowMs - step.startedAtMs - waitedMs)).coerceAtLeast(0L)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("agent-trace-long-${step.id}")
            .clip(AIRIShapes.lg)
            .border(1.dp, colors.frame, AIRIShapes.lg)
            .clickable { open = !open }
            .padding(12.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
            color = colors.text,
            maxLines = if (open) 4 else 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(stateText(step.state)) + " · " + DateUtils.formatElapsedTime(elapsed / 1_000L),
            style = MaterialTheme.typography.labelSmall,
            color = if (step.state == StepState.FAILED) traceFailureColor() else colors.muted,
        )
        AnimatedVisibility(open) {
            Column {
                if (output.isNotBlank()) {
                    // The end of a long output is where the result is.
                    Text(
                        output.takeLast(600),
                        style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                        color = colors.muted,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                TextButton(onClick = onOpen) { Text(stringResource(R.string.activity_long_open)) }
            }
        }
    }
}
