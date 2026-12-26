package com.airi.assistant.ui.activity

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.airi.assistant.ui.theme.AiriBorder
import com.airi.assistant.ui.theme.AiriCard
import com.airi.assistant.ui.theme.AiriCode
import com.airi.assistant.ui.theme.AiriCodeText
import com.airi.assistant.ui.theme.AiriLive
import com.airi.assistant.ui.theme.AiriText
import com.airi.assistant.ui.theme.AiriTextMuted

/** Colours of the trace panel only. The rest of the app keeps the AIRI theme. */
internal data class TraceColors(
    val text: Color,
    val muted: Color,
    val frame: Color,
    val surface: Color,
    val code: Color,
    val codeText: Color,
    val accent: Color,
)

/** The panel uses the app's palette, so it follows Dark, AMOLED and Light like every screen. */
@Composable
internal fun traceColors(): TraceColors = TraceColors(
    text = AiriText,
    muted = AiriTextMuted,
    frame = AiriBorder,
    surface = AiriCard,
    code = AiriCode,
    codeText = AiriCodeText,
    accent = AiriLive,
)
