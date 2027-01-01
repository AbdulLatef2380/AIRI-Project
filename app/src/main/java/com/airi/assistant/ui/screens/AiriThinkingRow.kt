package com.airi.assistant.ui.screens

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AiriTheme

/**
 * The AIRI mark, then "AIRI is thinking": the mark breathes and a highlight sweeps the words in
 * reading order. The direction comes from the label itself, so Arabic reads right to left even
 * inside a left-to-right parent.
 */
@Composable
internal fun AiriThinkingRow(label: String) {
    val rtl = label.any { it in '\u0600'..'\u06FF' }
    val animate = ValueAnimator.areAnimatorsEnabled()
    val transition = rememberInfiniteTransition(label = "thinking")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing)),
        label = "sweep",
    )
    val breath by transition.animateFloat(
        initialValue = 0.9f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "breath",
    )
    val base = AiriTheme.onSurfaceVariant
    // One full period per cycle, so the loop has no visible jump.
    val period = 320f
    val start = (if (rtl) -sweep else sweep) * period
    val brush = Brush.linearGradient(
        colors = listOf(base.copy(alpha = 0.45f), AiriTheme.onSurface, base.copy(alpha = 0.45f)),
        start = Offset(start, 0f),
        end = Offset(start + period, 0f),
        tileMode = TileMode.Repeated,
    )
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .clearAndSetSemantics { contentDescription = label },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // First child sits at the reading start: the right side in Arabic.
            Image(
                painter = painterResource(R.mipmap.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(24.dp).graphicsLayer {
                    val scale = if (animate) breath else 1f
                    scaleX = scale
                    scaleY = scale
                },
            )
            val direction = if (rtl) TextDirection.Rtl else TextDirection.Ltr
            Text(
                text = label,
                style = if (animate) TextStyle(brush = brush, fontSize = 15.sp, textDirection = direction)
                else TextStyle(color = base, fontSize = 15.sp, textDirection = direction),
            )
        }
    }
}
