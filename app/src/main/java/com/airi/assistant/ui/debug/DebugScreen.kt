package com.airi.assistant.ui.debug

import com.airi.assistant.ui.theme.AiriTextTertiary
import com.airi.assistant.ui.theme.SemanticError
import com.airi.assistant.ui.theme.SemanticSuccess
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Error
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.BugReport
import com.airi.assistant.ui.theme.CosmicAccentAlt
import com.airi.assistant.ui.theme.AiriTextMuted
import com.airi.assistant.ui.theme.AiriSurfaceColor
import com.airi.assistant.ui.theme.AiriBg
import com.airi.assistant.ui.theme.AiriTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R
import com.airi.assistant.core.debug.Diagnostics
import com.airi.assistant.core.debug.RuntimeStore
import com.airi.assistant.domain.verification.VerificationEvent
import com.airi.assistant.domain.verification.VerificationTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val BG: Color get() = AiriBg
private val CARD: Color get() = AiriSurfaceColor
private val LABEL: Color get() = AiriTextMuted
private val GREEN: Color get() = SemanticSuccess
private val RED: Color get() = SemanticError
private val BLUE: Color get() = CosmicAccentAlt
private val MONO     = FontFamily.Monospace

@Composable
fun DebugScreen(onBack: () -> Unit) {
    val runtime         by RuntimeStore.state.collectAsState()
    val events          by VerificationTracker.events.collectAsState()
    val diagnosticsPassing by Diagnostics.diagnosticsPassing.collectAsState()
    var isRunning       by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BG)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back), tint = AiriTheme.onSurfaceVariant)
            }
            Text(
                stringResource(R.string.debug_verification_layer),
                color = GREEN,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = {
                    isRunning = true
                },
                enabled = !isRunning
            ) {
                if (isRunning) {
                    CircularProgressIndicator(color = GREEN, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.debug_rerun), tint = AiriTheme.onSurfaceVariant)
                }
            }
        }

        LaunchedEffect(isRunning) {
            if (isRunning) {
                withContext(Dispatchers.Default) { Diagnostics.runDiagnostics() }
                isRunning = false
            }
        }

        Surface(
            color = if (diagnosticsPassing) GREEN.copy(alpha = 0.1f) else RED.copy(alpha = 0.15f),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    if (diagnosticsPassing) Icons.Outlined.CheckCircle else Icons.Outlined.Error,
                    contentDescription = null,
                    tint = AiriTheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    stringResource(
                        if (diagnosticsPassing) R.string.debug_diagnostics_passed
                        else R.string.debug_diagnostics_failed
                    ),
                    color = if (diagnosticsPassing) GREEN else RED,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
        }

        Section(stringResource(R.string.debug_runtime_state)) {
            MetricRow(stringResource(R.string.debug_query_type),    runtime.lastQueryType)
            MetricRow(stringResource(R.string.debug_first_token),   if (runtime.firstTokenMs == 0L) "-" else "${runtime.firstTokenMs} ms")
            MetricRow(stringResource(R.string.debug_total_latency), if (runtime.totalLatencyMs == 0L) "-" else "${runtime.totalLatencyMs} ms")
            MetricRow(stringResource(R.string.debug_p50_p90),     "${runtime.p50LatencyMs} / ${runtime.p90LatencyMs} ms")
            MetricRow(stringResource(R.string.debug_tokens_sec),    if (runtime.tokensPerSecond == 0f) "-" else "%.1f".format(runtime.tokensPerSecond))
            BoolRow(stringResource(R.string.debug_fast_path),   runtime.fastPath,  positiveColor = GREEN)
            BoolRow(stringResource(R.string.debug_was_cut),     runtime.wasCut,    positiveColor = RED)
            MetricRow(stringResource(R.string.debug_voice_state),   runtime.voiceState)
        }

        Section(stringResource(R.string.debug_event_history, events.size)) {
            if (events.isEmpty()) {
                Text(stringResource(R.string.debug_no_events), color = LABEL, fontSize = 12.sp)
            } else {
                events.takeLast(8).reversed().forEach { event ->
                    EventRow(event)
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = CARD, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                title.uppercase(),
                color = LABEL,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = LABEL, fontSize = 12.sp)
        Text(value, color = AiriTheme.onBackground, fontSize = 12.sp, fontFamily = MONO)
    }
}

@Composable
private fun BoolRow(label: String, value: Boolean, positiveColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = LABEL, fontSize = 12.sp)
        Text(
            if (value) "true" else "false",
            color = if (value) positiveColor else AiriTextTertiary,
            fontSize = 12.sp,
            fontFamily = MONO,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun EventRow(event: VerificationEvent) {
    val color = when {
        event.wasCut          -> RED
        event.type == "FAST"  -> GREEN
        else                  -> BLUE
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("●", color = color, fontSize = 12.sp)
        Text(event.type, color = color, fontSize = 12.sp, fontFamily = MONO,
            fontWeight = FontWeight.Bold, modifier = Modifier.width(36.dp))
        Text(event.queryType, color = LABEL, fontSize = 12.sp, fontFamily = MONO,
            modifier = Modifier.width(72.dp))
        Text(stringResource(R.string.debug_latency, event.latencyMs), color = AiriTheme.onBackground, fontSize = 12.sp, fontFamily = MONO,
            modifier = Modifier.width(56.dp))
        if (event.wasCut) {
            Text(stringResource(R.string.debug_cut), color = RED, fontSize = 12.sp, fontFamily = MONO, fontWeight = FontWeight.Bold)
        }
    }
}
