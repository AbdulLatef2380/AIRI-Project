package com.airi.assistant.ui.screens

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.airi.assistant.R
import com.airi.assistant.ui.components.rememberConfirmAction
import com.airi.assistant.voice.VoiceHealthTracker

@Composable
fun VoiceHealthScreen(onBack: () -> Unit) {
    val askConfirm = rememberConfirmAction()
    val health by VoiceHealthTracker.snapshot.collectAsState()
    val context = LocalContext.current
    val battery = remember(context) { readBattery(context) }
    val none = stringResource(R.string.voice_health_not_available)
    VoiceScaffold(stringResource(R.string.voice_health_title), onBack) {
        SettingsSection(
            title = stringResource(R.string.voice_health_sessions),
            hint = stringResource(R.string.voice_health_summary)
        ) {
            SettingsInfoRow(stringResource(R.string.voice_health_sessions), health.sessions.toString())
            SettingsInfoRow(stringResource(R.string.voice_health_completed), health.completedSessions.toString())
            SettingsInfoRow(stringResource(R.string.voice_health_wake_detections), health.wakeDetections.toString())
            SettingsInfoRow(stringResource(R.string.voice_health_errors), health.errorCount.toString())
            SettingsInfoRow(stringResource(R.string.voice_health_avg_latency), health.averageFirstAudioLatencyMs?.let { "$it ms" } ?: none)
            SettingsInfoRow(stringResource(R.string.voice_health_last_latency), health.lastFirstAudioLatencyMs?.let { "$it ms" } ?: none)
            SettingsInfoRow(stringResource(R.string.voice_health_last_error), health.lastErrorCode ?: none)
            SettingsInfoRow(stringResource(R.string.voice_health_battery), battery)
        }
        OutlinedButton(
            onClick = { askConfirm(R.string.confirm_reset_stats_title, R.string.confirm_reset_stats_body) { VoiceHealthTracker.reset() } },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.voice_health_reset))
        }
    }
}

private fun readBattery(context: Context): String {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return context.getString(R.string.voice_health_not_available)
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return context.getString(R.string.voice_health_not_available)
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    val percent = (level * 100 / scale).coerceIn(0, 100)
    return if (charging) context.getString(R.string.voice_health_charging, "$percent%") else "$percent%"
}
