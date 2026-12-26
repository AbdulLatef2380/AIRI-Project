package com.airi.assistant.ui.screens

import androidx.compose.material.icons.outlined.Error
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.BugReport
import com.airi.assistant.ui.theme.*

import com.airi.assistant.ui.theme.AiriTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.domain.diagnostics.DiagnosticsRunner
import com.airi.assistant.ui.theme.CosmicAccent
import com.airi.assistant.ui.viewmodel.ChatViewModel
import com.airi.assistant.ui.viewmodel.DebugState
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R

private val DarkSurface: Color get() = AiriBg
private val CardBg: Color get() = AiriSurfaceColor
private val LabelColor: Color get() = AiriTextMuted
private val PassGreen: Color get() = SemanticSuccess
private val FailRed        = Color(0xFFFF4444)
private val MonoFont       = FontFamily.Monospace

@Composable
fun DebugPanelScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit
) {
    val debugState        by viewModel.debugState.collectAsState()
    var diagReport        by remember { mutableStateOf<DiagnosticsRunner.DiagnosticsReport?>(null) }
    var isRunning         by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        isRunning = true
        diagReport = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            DiagnosticsRunner.runDiagnostics()
        }
        isRunning = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkSurface)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.Outlined.BugReport, contentDescription = stringResource(R.string.cd_debug), tint = AiriTheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.debug_panel_title), color = CosmicAccent, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }

        if (diagReport?.allPassed == false) {
            Surface(
                color = FailRed.copy(alpha = 0.15f),
                shape = AIRIShapes.xs,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Error, contentDescription = null, tint = AiriTheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.debug_diagnostics_failed_detail),
                        color = FailRed,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }
        }

        DebugSection(stringResource(R.string.debug_last_generation)) {
            DebugRow(stringResource(R.string.debug_model),           debugState.lastModelName)
            DebugRow(stringResource(R.string.debug_query_type),      debugState.lastQueryType)
            DebugRow(stringResource(R.string.debug_first_token),     if (debugState.lastFirstTokenMs < 0) "-" else "${debugState.lastFirstTokenMs} ms")
            DebugRow(stringResource(R.string.debug_total_latency),   if (debugState.lastTotalLatencyMs < 0) "-" else "${debugState.lastTotalLatencyMs} ms")
            DebugRow(stringResource(R.string.debug_p50_p90),       "${debugState.p50LatencyMs} / ${debugState.p90LatencyMs} ms")
            DebugRow(stringResource(R.string.debug_tokens_sec),      if (debugState.lastTokensPerSec == 0f) "-" else "%.1f".format(debugState.lastTokensPerSec))
            DebugBoolRow(stringResource(R.string.debug_fast_path),   debugState.lastIsFastPath)
            DebugBoolRow(stringResource(R.string.debug_was_cut),     debugState.lastWasCut)
        }

        DebugSection(stringResource(R.string.debug_voice)) {
            DebugRow(stringResource(R.string.debug_current_state), debugState.currentVoiceState)
        }

        DebugSection(stringResource(R.string.debug_diagnostics)) {
            if (isRunning) {
                CircularProgressIndicator(
                    color = CosmicAccent,
                    modifier = Modifier
                        .size(24.dp)
                        .padding(4.dp)
                )
            } else {
                val report = diagReport
                if (report == null) {
                    Text(stringResource(R.string.debug_no_results), color = LabelColor, fontSize = 12.sp)
                } else {
                    report.results.forEach { result ->
                        DiagTestRow(result)
                    }
                    Spacer(Modifier.height(4.dp))
                    val allPassed = report.allPassed
                    Surface(
                        color = (if (allPassed) PassGreen else FailRed).copy(alpha = 0.12f),
                        shape = AIRIShapes.xs
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (allPassed) Icons.Outlined.CheckCircle else Icons.Outlined.Error,
                                contentDescription = null,
                                tint = AiriTheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (allPassed) "All tests passed" else "One or more tests FAILED",
                                color = if (allPassed) PassGreen else FailRed,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }

        TextButton(
            onClick = {
                isRunning = true
                diagReport = null
            },
            modifier = Modifier.align(Alignment.End)
        ) {
            Text(stringResource(R.string.debug_rerun_diagnostics), color = CosmicAccent, fontSize = 12.sp)
        }

        LaunchedEffect(isRunning) {
            if (isRunning && diagReport == null) {
                diagReport = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    DiagnosticsRunner.runDiagnostics()
                }
                isRunning = false
            }
        }
    }
}

@Composable
private fun DebugSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = CardBg,
        shape = AIRIShapes.sm,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                title.uppercase(),
                color = LabelColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.2.sp
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun DebugRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = LabelColor, fontSize = 12.sp)
        Text(value, color = AiriTheme.onBackground, fontSize = 12.sp, fontFamily = MonoFont)
    }
}

@Composable
private fun DebugBoolRow(label: String, value: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = LabelColor, fontSize = 12.sp)
        Text(
            if (value) "true" else "false",
            color = if (value) PassGreen else AiriTheme.onSurface.copy(alpha = 0.5f),
            fontSize = 12.sp,
            fontFamily = MonoFont,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun DiagTestRow(result: DiagnosticsRunner.TestResult) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            if (result.passed) Icons.Outlined.CheckCircle else Icons.Outlined.Error,
            contentDescription = null,
            tint = AiriTheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp).padding(top = 1.dp)
        )
        Spacer(Modifier.width(6.dp))
        Column {
            Text(
                result.name,
                color = if (result.passed) AiriTheme.onSurface else FailRed,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(result.detail, color = LabelColor, fontSize = 10.sp, fontFamily = MonoFont)
        }
    }
}
