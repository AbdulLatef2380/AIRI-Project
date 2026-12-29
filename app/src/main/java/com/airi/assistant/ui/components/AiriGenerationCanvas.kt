package com.airi.assistant.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.airi.assistant.R
import com.airi.assistant.ui.theme.AIRIShapes
import com.airi.assistant.ui.theme.AiriTheme
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/** One visual identity per kind of generation: its own colour, shape, motion and wording. */
enum class AiriGenerationKind(val tint: Color, val title: Int, val ratio: Float, val periodMs: Int) {
    IMAGE(Color(0xFF7C5FFF), R.string.gen_canvas_image, 1.15f, 2600),
    VIDEO(Color(0xFFFF7A59), R.string.gen_canvas_video, 1.9f, 1800),
    PRESENTATION(Color(0xFF14B8A6), R.string.gen_canvas_presentation, 1.6f, 3200),
    EXPLANATION(Color(0xFF3B9EFF), R.string.gen_canvas_explanation, 2.8f, 2400);

    companion object {
        fun forTool(toolName: String?): AiriGenerationKind? = when (toolName) {
            "generate_image_from_prompt", "generate_image", "process_image" -> IMAGE
            "generate_video_from_prompt", "generate_video", "process_video" -> VIDEO
            "generate_presentation" -> PRESENTATION
            else -> null
        }
    }
}

/** Indeterminate on purpose: providers report no real progress, so no percentage is invented. */
@Composable
fun AiriGenerationCanvas(kind: AiriGenerationKind, modifier: Modifier = Modifier) {
    val phase by rememberInfiniteTransition(label = "generation").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(kind.periodMs, easing = LinearEasing)),
        label = "phase",
    )
    Column(modifier.fillMaxWidth()) {
        Text(
            stringResource(kind.title),
            style = MaterialTheme.typography.labelLarge,
            color = AiriTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .aspectRatio(kind.ratio)
                .clip(AIRIShapes.xl)
                .background(kind.tint.copy(alpha = 0.07f)),
        ) {
            clipRect {
                when (kind) {
                    AiriGenerationKind.IMAGE -> prism(kind.tint, phase)
                    AiriGenerationKind.VIDEO -> filmstrip(kind.tint, phase)
                    AiriGenerationKind.PRESENTATION -> deck(kind.tint, phase)
                    AiriGenerationKind.EXPLANATION -> thread(kind.tint, phase)
                }
            }
        }
    }
}

/** 0..1 bump that travels as [phase] advances. */
private fun pulse(phase: Float, at: Float, width: Float = 0.28f): Float {
    val d = abs(phase - at).let { minOf(it, 1f - it) }
    return (1f - d / width).coerceIn(0f, 1f)
}

/** Image: crystal facets light up in a ring spreading from the centre. */
private fun DrawScope.prism(tint: Color, phase: Float) {
    val cell = size.width / 7f
    val rows = (size.height / cell).toInt() + 1
    val reach = hypot(size.width, size.height) / 2f
    for (row in 0 until rows) for (col in 0 until 7) {
        val x = col * cell
        val y = row * cell
        repeat(2) { half ->
            val facet = Path().apply {
                if (half == 0) { moveTo(x, y); lineTo(x + cell, y); lineTo(x, y + cell) }
                else { moveTo(x + cell, y); lineTo(x + cell, y + cell); lineTo(x, y + cell) }
                close()
            }
            val dist = hypot(x + cell / 2 - size.width / 2, y + cell / 2 - size.height / 2) / reach
            val glow = pulse(phase, (dist * 0.8f + half * 0.07f) % 1f)
            val hue = if ((row + col + half) % 3 == 0) Color(0xFFE879F9) else tint
            drawPath(facet, hue.copy(alpha = 0.05f + 0.55f * glow))
        }
    }
}

/** Video: frames roll past under a fixed playhead, with a timeline below. */
private fun DrawScope.filmstrip(tint: Color, phase: Float) {
    val frame = size.width / 3f
    val top = size.height * 0.16f
    val height = size.height * 0.54f
    for (i in -1..3) {
        val x = i * frame + phase * frame
        drawRoundRect(tint.copy(alpha = 0.22f), Offset(x + 6f, top), Size(frame - 12f, height), CornerRadius(18f))
        for (hole in 0 until 4) {
            val hx = x + hole * frame / 4 + frame / 16
            drawRect(tint.copy(alpha = 0.45f), Offset(hx, top * 0.4f), Size(frame / 10, top * 0.3f))
            drawRect(tint.copy(alpha = 0.45f), Offset(hx, top + height + top * 0.3f), Size(frame / 10, top * 0.3f))
        }
    }
    drawLine(tint, Offset(center.x, top * 0.5f), Offset(center.x, top + height + 8f), strokeWidth = 4f)
    val y = size.height * 0.9f
    drawLine(tint.copy(alpha = 0.25f), Offset(24f, y), Offset(size.width - 24f, y), strokeWidth = 8f)
    drawLine(tint, Offset(24f, y), Offset(24f + (size.width - 48f) * phase, y), strokeWidth = 8f)
}

/** Presentation: a fanned deck whose front slide assembles title then bullets. */
private fun DrawScope.deck(tint: Color, phase: Float) {
    val card = Size(size.width * 0.66f, size.height * 0.68f)
    val at = Offset((size.width - card.width) / 2, (size.height - card.height) / 2)
    for (i in 2 downTo 1) rotate(i * 5f) {
        drawRoundRect(tint.copy(alpha = 0.14f), at + Offset(i * 14f, -i * 8f), card, CornerRadius(22f))
    }
    drawRoundRect(tint.copy(alpha = 0.30f), at, card, CornerRadius(22f))
    val widths = floatArrayOf(0.55f, 0.76f, 0.64f, 0.70f)
    widths.forEachIndexed { i, w ->
        val grow = ((phase * 5f) - i).coerceIn(0f, 1f)
        val line = if (i == 0) card.height * 0.13f else card.height * 0.07f
        val y = at.y + card.height * (0.16f + i * 0.20f)
        drawRoundRect(tint, Offset(at.x + card.width * 0.1f, y), Size(card.width * w * grow, line), CornerRadius(line))
    }
}

/** Explanation: ideas joined one after another along a single thread. */
private fun DrawScope.thread(tint: Color, phase: Float) {
    val count = 5
    val step = (size.width - 64f) / (count - 1)
    val points = List(count) { Offset(32f + it * step, center.y + sin(it * 1.7f) * size.height * 0.24f) }
    val head = phase * count
    for (i in 0 until count - 1) {
        drawLine(tint.copy(alpha = 0.18f), points[i], points[i + 1], strokeWidth = 4f)
        val t = (head - i).coerceIn(0f, 1f)
        drawLine(tint, points[i], points[i] + (points[i + 1] - points[i]) * t, strokeWidth = 4f)
    }
    points.forEachIndexed { i, p ->
        val lit = head >= i
        drawCircle(tint.copy(alpha = if (lit) 1f else 0.25f), if (lit) 13f else 9f, p)
        drawCircle(tint.copy(alpha = 0.25f * pulse(phase, i / count.toFloat())), 30f, p)
    }
}
