package com.airi.assistant.ui.debug

import com.airi.assistant.ui.theme.SemanticError
import com.airi.assistant.ui.theme.AiriTextTertiary
import com.airi.assistant.ui.theme.SemanticSuccess
import com.airi.assistant.ui.theme.CosmicAccentAlt
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.domain.verification.VerificationEvent
import com.airi.assistant.domain.verification.VerificationTracker
import com.airi.assistant.ui.theme.AiriTheme

private val GREEN: Color get() = SemanticSuccess
private val BLUE: Color get() = CosmicAccentAlt
private val RED: Color get() = SemanticError
private val MONO   = FontFamily.Monospace

const val DEBUG_OVERLAY_PREFS = "airi_debug"
const val KEY_DEBUG_OVERLAY_ENABLED = "debug_overlay_enabled"

/** Read once on composition. The overlay defaults to OFF so it cannot block the chat
 *  view (Bug #14). Power users can flip the flag via:
 *      adb shell am broadcast -a com.airi.assistant.DEBUG_OVERLAY --ez enabled true
 *  or any future settings hook (no UI change required for the fix itself).
 */
@Composable
private fun rememberDebugOverlayEnabled(): Boolean {
    val ctx = LocalContext.current
    val enabled = remember {
        val prefs = ctx.getSharedPreferences(DEBUG_OVERLAY_PREFS, Context.MODE_PRIVATE)
        prefs.getBoolean(KEY_DEBUG_OVERLAY_ENABLED, false)
    }
    return enabled
}

@Composable
fun DebugOverlay() {
    val overlayEnabled = rememberDebugOverlayEnabled()
    if (!overlayEnabled) return                       // ← off by default; never blocks chat

    val events by VerificationTracker.events.collectAsState()
    val last   = events.lastOrNull()

    AnimatedVisibility(
        visible = last != null,
        enter   = fadeIn(),
        exit    = fadeOut(),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .wrapContentWidth(Alignment.End)
    ) {
        if (last != null) {
            DebugCard(event = last)
        }
    }
}

@Composable
private fun DebugCard(event: VerificationEvent) {
    val typeColor = when {
        event.wasCut       -> RED
        event.type == "FAST" -> GREEN
        else               -> BLUE
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = AiriTheme.surface.copy(alpha = 0.85f)),
        shape  = RoundedCornerShape(8.dp),
        modifier = Modifier.wrapContentSize()
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "● ${event.type}",
                    color      = typeColor,
                    fontSize   = 12.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = MONO
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    event.queryType,
                    color    = AiriTextTertiary,
                    fontSize = 12.sp,
                    fontFamily = MONO
                )
            }
            Spacer(Modifier.height(2.dp))
            OverlayRow("Latency", "${event.latencyMs} ms",
                if (event.latencyMs < 100) GREEN else if (event.latencyMs < 3000) BLUE else RED)
            OverlayRow("P50/P90", "${VerificationTracker.p50LatencyMs()}/${VerificationTracker.p90LatencyMs()} ms", BLUE)
            OverlayRow("Tokens",  "${event.tokens}",    AiriTheme.onSurface)
            OverlayRow("Cut",     "${event.wasCut}",    if (event.wasCut) RED else AiriTheme.onSurface.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun OverlayRow(label: String, value: String, valueColor: Color) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = AiriTextTertiary, fontSize = 12.sp, fontFamily = MONO,
            modifier = Modifier.width(44.dp))
        Text(value, color = valueColor, fontSize = 12.sp, fontFamily = MONO, fontWeight = FontWeight.SemiBold)
    }
}
