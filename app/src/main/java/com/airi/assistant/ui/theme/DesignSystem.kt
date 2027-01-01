package com.airi.assistant.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ─────────────────────────────────────────────────────────────────────────────
// AIRI Design System — unified tokens for all UI layers
// Single source of truth for spacing, motion, surfaces, gradients, shadows
// ─────────────────────────────────────────────────────────────────────────────

// ── Spacing scale ─────────────────────────────────────────────────────────────
object AIRISpacing {
    val xs  : Dp = 4.dp
    val sm  : Dp = 8.dp
    val md  : Dp = 12.dp
    val lg  : Dp = 16.dp
    val xl  : Dp = 20.dp
    val xxl : Dp = 24.dp
    val xxxl: Dp = 32.dp
    val huge: Dp = 48.dp

    // Component-specific
    val inputBarPadding  : Dp = 12.dp
    val cardPadding      : Dp = 16.dp
    val screenPadding    : Dp = 16.dp
    val panelPadding     : Dp = 14.dp
    val messagePadding   : Dp = 14.dp
    val bubbleHorizPad   : Dp = 14.dp
    val bubbleVertPad    : Dp = 10.dp
    val bottomNavHeight  : Dp = 62.dp
    val topBarHeight     : Dp = 56.dp
}

// ── Corner radius system ──────────────────────────────────────────────────────
object AIRIShapes {
    val xs     = RoundedCornerShape(6.dp)
    val sm     = RoundedCornerShape(10.dp)
    val md     = RoundedCornerShape(14.dp)
    val lg     = RoundedCornerShape(18.dp)
    val xl     = RoundedCornerShape(22.dp)
    val pill   = RoundedCornerShape(50)
    // Chat bubbles
    val userBubble = RoundedCornerShape(topStart = 18.dp, topEnd = 4.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    val aiBubble   = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp)
    val sheet      = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
}

// ── Motion system ─────────────────────────────────────────────────────────────
object AIRIAnimations {
    // Durations (ms)
    const val FAST    = 160
    const val NORMAL  = 280
    const val SLOW    = 400
    const val SLOWER  = 600
    const val BREATHE = 2_000

    // Easing curves
    val emphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val emphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)
    val standardEasing       = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
    val springy              = FastOutSlowInEasing

    // Preset tweens
    fun fast()   = tween<Float>(FAST,   easing = emphasizedDecelerate)
    fun normal() = tween<Float>(NORMAL, easing = standardEasing)
    fun slow()   = tween<Float>(SLOW,   easing = emphasizedDecelerate)
}

// ── Surface / glass system ────────────────────────────────────────────────────
object AIRISurfaces {
    // Base surfaces
    val base: Color get() = SurfaceBase
    val raised: Color get() = SurfaceRaised
    val floating: Color get() = SurfaceFloating
    val highlight: Color get() = SurfaceHighlight
    val card: Color get() = SurfaceCard

    // Glass overlays
    // Resolve translucent surfaces from the active Material scheme.  Using the
    // old dark-palette constants here made cards and borders disappear in light mode.
    val glass: Color @Composable get() = AiriTheme.surfaceVariant.copy(alpha = if (AiriTheme.background.luminance() > 0.5f) 0.92f else 0.85f)
    val glassBorder: Color @Composable get() = AiriTheme.outline.copy(alpha = if (AiriTheme.background.luminance() > 0.5f) 0.5f else 0.9f)
    val glassPurple: Color get() = GlassPurple
    val glassBorderP: Color get() = GlassPurpleBorder

    // Semantic state surfaces
    val successSurface: Color get() = SemanticSuccess.copy(alpha = 0.12f)
    val errorSurface: Color get() = SemanticError.copy(alpha = 0.12f)
    val warnSurface: Color get() = SemanticWarn.copy(alpha = 0.12f)
    val accentSurface: Color get() = CosmicAccent.copy(alpha = 0.14f)
}

// ── Gradient system ───────────────────────────────────────────────────────────
object AIRIGradients {
    // Atmospheric background glow (top-center neutral blue)
    val atmosphericGlow: Brush get() = Brush.radialGradient(
        colors = listOf(
            AiriText.copy(alpha = 0.06f),
            AiriText.copy(alpha = 0.03f),
            Color.Transparent
        )
    )

    // Agent activity pulse
    val agentPulse: Brush get() = Brush.radialGradient(
        colors = listOf(
            CosmicAccent.copy(alpha = 0.35f),
            CosmicAccent.copy(alpha = 0.0f)
        )
    )

    // Chat input bar gradient
    val inputBar: Brush get() = Brush.verticalGradient(
        colors = listOf(Color.Transparent, CosmicBlack.copy(alpha = 0.8f))
    )

    // User bubble gradient
    val userBubble: Brush get() = Brush.linearGradient(
        colors = listOf(CosmicAccent, CosmicAccentDark)
    )

    // Voice state glow
    val voiceListening: Brush get() = Brush.radialGradient(
        colors = listOf(
            AiriLive.copy(alpha = 0.4f),
            Color.Transparent
        )
    )
    val voiceSpeaking: Brush get() = Brush.radialGradient(
        colors = listOf(
            CosmicAccent.copy(alpha = 0.5f),
            Color.Transparent
        )
    )

    // Connector health
    @Composable
    fun connectorGradient(isConnected: Boolean) = Brush.linearGradient(
        colors = if (isConnected)
            listOf(SemanticSuccess.copy(alpha = 0.15f), SemanticSuccess.copy(alpha = 0.05f))
        else
            listOf(AiriTheme.onSurface.copy(alpha = 0.05f), AiriTheme.onSurface.copy(alpha = 0.02f))
    )

    // Agent task state
    fun taskGradient(isActive: Boolean) = Brush.linearGradient(
        colors = if (isActive)
            listOf(CosmicAccent.copy(alpha = 0.18f), CosmicAccent.copy(alpha = 0.06f))
        else
            listOf(SurfaceRaised, SurfaceCard)
    )

    // Settings row
    val settingsRow: Brush get() = Brush.linearGradient(
        colors = listOf(SurfaceFloating, SurfaceCard)
    )
}

// ── Semantic color helpers ────────────────────────────────────────────────────
object AIRIColors {
    // Agent state colors
    val agentPlanning: Color get() = CosmicAccent
    val agentExecuting: Color get() = AiriLive
    val agentReflecting: Color get() = CosmicAccentAlt
    val agentCompleted: Color get() = SemanticSuccess
    val agentFailed: Color get() = SemanticError
    val agentRecovering: Color get() = SemanticWarn
    val agentIdle: Color @Composable get() = AiriTheme.onSurface.copy(alpha = 0.35f)

    // Connector state colors
    val connectorOnline: Color get() = SemanticSuccess
    val connectorOffline: Color @Composable get() = AiriTheme.onSurface.copy(alpha = 0.25f)
    val connectorError: Color get() = SemanticError
    val connectorPending: Color get() = SemanticWarn

    // Voice state colors
    val voiceIdle: Color @Composable get() = AiriTheme.onSurface.copy(alpha = 0.5f)
    val voiceListening: Color get() = AiriLive
    val voiceSpeaking: Color get() = CosmicAccent
    val voiceProcessing: Color get() = SemanticWarn
    val voiceError: Color get() = SemanticError

    // Task state colors
    val taskQueued: Color @Composable get() = AiriTheme.onSurface.copy(alpha = 0.4f)
    val taskRunning: Color get() = CosmicAccent
    val taskDone: Color get() = SemanticSuccess
    val taskFailed: Color get() = SemanticError
    val taskRetrying: Color get() = SemanticWarn
    val taskCancelled: Color @Composable get() = AiriTheme.onSurface.copy(alpha = 0.25f)
}

// ── Elevation / shadow tokens (expressed as alpha on surface layers) ──────────
object AIRIShadows {
    // Simulate elevation with background tinting
    val elevation0: Color get() = SurfaceBase
    val elevation1: Color get() = SurfaceRaised
    val elevation2: Color get() = SurfaceFloating
    val elevation3: Color get() = SurfaceHighlight
    val elevation4: Color get() = SurfaceCard

    // Glow radii (dp)
    val glowSmall  : Dp = 12.dp
    val glowMedium : Dp = 24.dp
    val glowLarge  : Dp = 48.dp

    // Glow colors
    val accentGlow: Color get() = CosmicAccent.copy(alpha = 0.25f)
    val successGlow: Color get() = SemanticSuccess.copy(alpha = 0.22f)
    val errorGlow: Color get() = SemanticError.copy(alpha = 0.22f)
}



// Global semantic colors are defined in Color.kt
