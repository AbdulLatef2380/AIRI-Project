package com.airi.assistant.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Which palette is active. Written by AiriTheme, read by every token below. */
enum class AiriVariant { DARK, AMOLED, LIGHT }

object AiriPalette {
    var variant by mutableStateOf(AiriVariant.DARK)
}

private fun pick(dark: Long, amoled: Long, light: Long): Color = Color(
    when (AiriPalette.variant) {
        AiriVariant.DARK -> dark
        AiriVariant.AMOLED -> amoled
        AiriVariant.LIGHT -> light
    }
)

// Tokens are getters so they follow the active mode, inside or outside composition.
// Do not cache them in a top-level or object `val`; use `val x: Color get() = ...`.

// ── Accent: white on dark, near-black on light ───────────────────────────────
val CosmicAccent: Color get() = pick(0xFFFFFFFF, 0xFFFFFFFF, 0xFF171717)
val CosmicOnAccent: Color get() = pick(0xFF151515, 0xFF000000, 0xFFFFFFFF)
val CosmicAccentAlt: Color get() = pick(0xFFD4D4D6, 0xFFD4D4D6, 0xFF5F5F5F)
val CosmicAccentDark: Color get() = pick(0xFFF4F4F5, 0xFFF4F4F5, 0xFF333333)
val CosmicGlow: Color get() = CosmicAccent

// ── Blue is reserved for links and the live work indicator ───────────────────
val AiriLink: Color get() = pick(0xFF5AA9FF, 0xFF5AA9FF, 0xFF0B5FC0)
val AiriLive: Color get() = pick(0xFF0082F2, 0xFF0082F2, 0xFF006BC7)

// ── AIRI Computer: one hue per kind of work, on the rail and in achievements ─
val AiriKindWeb: Color get() = pick(0xFF5AA9FF, 0xFF5AA9FF, 0xFF0B5FC0)
val AiriKindFile: Color get() = pick(0xFF4FD1B5, 0xFF4FD1B5, 0xFF0A7A63)
val AiriKindCommand: Color get() = pick(0xFFB69CFF, 0xFFB69CFF, 0xFF6541C4)
val AiriKindMemory: Color get() = pick(0xFFF29AC1, 0xFFF29AC1, 0xFFAD2F6B)

// ── Neutral surfaces and text ────────────────────────────────────────────────
val AiriBg: Color get() = pick(0xFF151515, 0xFF000000, 0xFFFFFFFF)
val AiriSurfaceColor: Color get() = pick(0xFF1C1C1C, 0xFF0E0E0E, 0xFFF7F7F6)
val AiriCard: Color get() = pick(0xFF262626, 0xFF1C1C1C, 0xFFF0F0EF)
val AiriUserBubble: Color get() = pick(0xFF363636, 0xFF262626, 0xFFECECEB)
val AiriBorder: Color get() = pick(0xFF303030, 0xFF262626, 0xFFDEDEDC)
val AiriText: Color get() = pick(0xFFF4F4F5, 0xFFF4F4F5, 0xFF171717)
val AiriTextMuted: Color get() = pick(0xFFD4D4D6, 0xFFD4D4D6, 0xFF5F5F5F)
val AiriCode = Color(0xFF282C35)
val AiriCodeHeader = Color(0xFF30343D)
val AiriCodeText = Color(0xFFABB2BF)

val CosmicBlack: Color get() = AiriBg
val CosmicDarkBlue: Color get() = AiriSurfaceColor
val SurfaceBase: Color get() = AiriSurfaceColor
val SurfaceRaised: Color get() = AiriCard
val SurfaceFloating: Color get() = AiriCard
val SurfaceHighlight: Color get() = AiriUserBubble
val SurfaceCard: Color get() = AiriSurfaceColor

// ── Glass / translucent surfaces ─────────────────────────────────────────────
val GlassWhite: Color get() = AiriText.copy(alpha = 0.06f)
val GlassWhiteBorder: Color get() = AiriText.copy(alpha = 0.08f)
val GlassPurple: Color get() = CosmicAccent.copy(alpha = 0.06f)
val GlassPurpleBorder: Color get() = CosmicAccent.copy(alpha = 0.18f)

// ── Semantic feedback (darker on light for contrast) ─────────────────────────
val SemanticSuccess: Color get() = pick(0xFF30D158, 0xFF30D158, 0xFF087A3D)
val SemanticError: Color get() = pick(0xFFFF453A, 0xFFFF453A, 0xFFB3261E)
val SemanticWarn: Color get() = pick(0xFFFFD60A, 0xFFFFD60A, 0xFF8A6100)

val SemanticSuccessContainer: Color get() = SemanticSuccess.copy(alpha = 0.12f)
val SemanticErrorContainer: Color get() = SemanticError.copy(alpha = 0.12f)
val SemanticWarnContainer: Color get() = SemanticWarn.copy(alpha = 0.12f)
