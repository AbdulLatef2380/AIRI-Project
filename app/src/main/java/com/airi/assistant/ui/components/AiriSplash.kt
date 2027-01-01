package com.airi.assistant.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.airi.assistant.R
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private val Glow = listOf(Color(0xFF22D3EE), Color(0xFF9333EA), Color(0xFFDB2777))
private const val TOTAL = 2700
private const val GRID = 15

/** Opening moment: the AIRI atom assembles from its own shards, turns, catches the light and hands over to the app. */
@Composable
fun AiriSplash(onDone: () -> Unit) {
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        time.animateTo(TOTAL.toFloat(), tween(TOTAL, easing = LinearEasing))
        onDone()
    }
    // 0..1 progress of one phase, eased so it starts and lands softly.
    fun phase(from: Int, to: Int): Float {
        val x = ((time.value - from) / (to - from)).coerceIn(0f, 1f)
        return x * x * (3 - 2 * x)
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - phase(2400, TOTAL) }
            .background(Color(0xFF0B0B0C))
            .pointerInput(Unit) { detectTapGestures { onDone() } },
        contentAlignment = Alignment.Center,
    ) {
        val atom = ImageBitmap.imageResource(R.drawable.airi_atom)
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            val side = 180.dp.toPx()
            val left = center.x - side / 2
            val top = center.y - side / 2
            drawCircle(
                Brush.radialGradient(
                    listOf(Glow[1].copy(alpha = 0.30f * phase(700, 1600)), Color.Transparent),
                    center = center, radius = side * 0.85f,
                ),
                radius = side * 0.85f,
            )
            // A short turn after assembly that returns exactly to the icon's own pose.
            val turn = phase(1350, 2050)
            rotate(18f * sin(turn * PI).toFloat() * (1f - 0.3f * turn)) {
                val whole = phase(1250, 1400)
                if (whole < 1f) {
                    // Shards of the icon spiral in, those nearest the nucleus first.
                    val step = side / GRID
                    for (row in 0 until GRID) for (col in 0 until GRID) {
                        val dx = (col + 0.5f) / GRID - 0.5f
                        val dy = (row + 0.5f) / GRID - 0.5f
                        val delay = (hypot(dx, dy) * 500).toInt() + (col * 7 + row * 13) % 9 * 12
                        val p = phase(delay, delay + 800)
                        if (p <= 0f) continue
                        val angle = atan2(dy, dx) - 2.4f * (1 - p)
                        val reach = hypot(dx, dy) * side * (1f + 1.6f * (1 - p))
                        val x = center.x + cos(angle) * reach - step / 2
                        val y = center.y + sin(angle) * reach - step / 2
                        drawImage(
                            atom,
                            srcOffset = IntOffset(col * atom.width / GRID, row * atom.height / GRID),
                            srcSize = IntSize(atom.width / GRID, atom.height / GRID),
                            dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
                            dstSize = IntSize(ceil(step).toInt(), ceil(step).toInt()),
                            alpha = p * (1f - whole),
                        )
                    }
                }
                if (whole > 0f) {
                    drawImage(
                        atom,
                        dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                        dstSize = IntSize(side.roundToInt(), side.roundToInt()),
                        alpha = whole,
                    )
                }
            }
            // One light sweeps across the finished icon, only over pixels already drawn there.
            val sweep = phase(1850, 2350)
            if (sweep > 0f && sweep < 1f) {
                val x = left + side * (-0.5f + 2f * sweep)
                drawRect(
                    Brush.linearGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color.Transparent),
                        start = Offset(x - side * 0.22f, top),
                        end = Offset(x + side * 0.22f, top + side * 0.35f),
                    ),
                    topLeft = Offset(left, top), size = Size(side, side), blendMode = BlendMode.SrcAtop,
                )
            }
        }
    }
}
