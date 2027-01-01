package com.airi.assistant.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    @After
    fun restore() {
        AiriPalette.variant = AiriVariant.DARK
    }

    @Test
    fun textStaysReadableInEveryVariant() {
        AiriVariant.entries.forEach { variant ->
            AiriPalette.variant = variant
            AiriAccent.entries.forEach { accent ->
                AiriPalette.accent = accent
                assertTrue("$variant $accent", contrast(CosmicOnAccent, CosmicAccent) >= 4.5f)
                assertTrue("$variant $accent on background", contrast(CosmicAccent, AiriBg) >= 4.5f)
            }
            AiriPalette.accent = AiriAccent.NEUTRAL
            listOf(
                "text on background" to (AiriText to AiriBg),
                "muted on card" to (AiriTextMuted to AiriCard),
                "tertiary on card" to (AiriTextTertiary to AiriCard),
                "text on user bubble" to (AiriText to AiriUserBubble),
                "content on accent" to (CosmicOnAccent to CosmicAccent),
                "link on background" to (AiriLink to AiriBg),
            ).forEach { (name, pair) ->
                assertTrue("$variant $name", contrast(pair.first, pair.second) >= 4.5f)
            }
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val (high, low) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (high + 0.05f) / (low + 0.05f)
    }
}
