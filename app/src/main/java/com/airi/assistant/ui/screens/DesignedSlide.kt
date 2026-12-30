package com.airi.assistant.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.airi.assistant.attachments.PptxGenerator
import com.airi.assistant.attachments.SlideDesign

/** A slide is 960 points wide; text on screen keeps the same share of the width. */
private const val SLIDE_POINTS = 960f

/**
 * One slide drawn from [SlideDesign], the same description the file is written from.
 *
 * [skeleton] shows the layout with bars in place of the words the model will write. [thumbnail]
 * keeps only the shapes and a title large enough to read on a card.
 */
@Composable
internal fun DesignedSlide(
    pack: PptxGenerator.Pack,
    index: Int,
    title: String,
    lines: List<String>,
    rtl: Boolean,
    modifier: Modifier = Modifier,
    skeleton: Boolean = false,
    thumbnail: Boolean = false,
    showTitle: Boolean = true,
) {
    fun colour(hex: String) = Color(0xFF000000L or hex.toLong(16))
    val ink = colour(pack.text)
    val accent = colour(pack.accent)
    val page = SlideDesign.page(index, title, lines)
    // Offsets below are measured from where the deck is read, which need not match the app.
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.aspectRatio(16f / 9f).background(colour(pack.background)).clipToBounds()) {
            val width = maxWidth
            val height = maxHeight
            val density = LocalDensity.current
            fun at(x: Long, y: Long, w: Long, h: Long) = Modifier
                .offset(width * (x.toFloat() / SlideDesign.WIDTH), height * (y.toFloat() / SlideDesign.HEIGHT))
                .size(width * (w.toFloat() / SlideDesign.WIDTH), height * (h.toFloat() / SlideDesign.HEIGHT))

            @Composable
            fun words(piece: SlideDesign.Words, points: Int, box: Modifier, bold: Boolean = false) {
                val size = with(density) { (width * (points / SLIDE_POINTS)).toSp() }
                Text(
                    piece.text,
                    modifier = box,
                    color = if (piece.ink == SlideDesign.Ink.ACCENT) accent else ink,
                    fontSize = size,
                    lineHeight = size * 1.25f,
                    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Start,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            page.blocks.forEach { Box(at(it.x, it.y, it.w, it.h).background(accent.copy(alpha = it.alpha / 100f))) }
            val head = page.title
            val bottom = page.layout != SlideDesign.Layout.COVER
            if (showTitle) Box(
                at(head.x, head.y, head.w, if (thumbnail) SlideDesign.HEIGHT - head.y else head.h),
                contentAlignment = if (bottom) androidx.compose.ui.Alignment.BottomStart else androidx.compose.ui.Alignment.TopStart,
            ) { words(head, if (thumbnail) 88 else head.points, Modifier, bold = true) }
            if (!thumbnail) {
                page.words.forEach {
                    if (skeleton) {
                        Box(at(it.x + 91440L, it.y + 137160L, it.w * 2 / 3, 137160L).background(ink.copy(alpha = 0.18f)))
                    } else words(it, it.points, at(it.x, it.y, it.w, it.h))
                }
                if (page.layout == SlideDesign.Layout.LIST) repeat(4) {
                    Box(at(head.x, 2194560L + it * 640080L, head.w * (9 - it) / 10, 137160L).background(ink.copy(alpha = 0.18f)))
                }
            }
            // The thread: a hairline and a dot that travels as the deck goes on.
            Box(at(838200L, 6492240L, 10515600L, 27432L).background(accent))
            Box(at(838200L + index * 2286000L, 6430010L, 137160L, 137160L).background(accent, CircleShape))
        }
    }
}
