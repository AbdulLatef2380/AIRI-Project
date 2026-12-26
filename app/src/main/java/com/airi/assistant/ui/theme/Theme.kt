package com.airi.assistant.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

// Static values mirror the palette in Color.kt. No blue or purple tint anywhere.
internal val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFFFFFFF),
    onPrimary = Color(0xFF151515),
    primaryContainer = Color(0xFF363636),
    onPrimaryContainer = Color(0xFFDADADA),
    inversePrimary = Color(0xFF151515),
    secondary = Color(0xFFACACAC),
    onSecondary = Color(0xFF151515),
    secondaryContainer = Color(0xFF363636),
    onSecondaryContainer = Color(0xFFDADADA),
    tertiary = Color(0xFF30D158),
    onTertiary = Color(0xFF151515),
    tertiaryContainer = Color(0xFF262626),
    onTertiaryContainer = Color(0xFFDADADA),
    background = Color(0xFF151515),
    onBackground = Color(0xFFDADADA),
    surface = Color(0xFF1C1C1C),
    onSurface = Color(0xFFDADADA),
    surfaceVariant = Color(0xFF262626),
    onSurfaceVariant = Color(0xFFACACAC),
    surfaceTint = Color(0xFF1C1C1C),
    inverseSurface = Color(0xFFDADADA),
    inverseOnSurface = Color(0xFF151515),
    outline = Color(0xFF303030),
    outlineVariant = Color(0xFF303030),
    surfaceBright = Color(0xFF262626),
    surfaceDim = Color(0xFF151515),
    surfaceContainerLowest = Color(0xFF151515),
    surfaceContainerLow = Color(0xFF1C1C1C),
    surfaceContainer = Color(0xFF1C1C1C),
    surfaceContainerHigh = Color(0xFF262626),
    surfaceContainerHighest = Color(0xFF262626),
    error = Color(0xFFFF453A),
    onError = Color(0xFF151515),
    errorContainer = Color(0xFF3A1F1E),
    onErrorContainer = Color(0xFFFFDAD6),
)

internal val AmoledColorScheme = darkColorScheme(
    primary = Color(0xFFFFFFFF),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF262626),
    onPrimaryContainer = Color(0xFFDADADA),
    inversePrimary = Color(0xFF000000),
    secondary = Color(0xFFACACAC),
    onSecondary = Color(0xFF000000),
    secondaryContainer = Color(0xFF262626),
    onSecondaryContainer = Color(0xFFDADADA),
    tertiary = Color(0xFF30D158),
    onTertiary = Color(0xFF000000),
    tertiaryContainer = Color(0xFF1C1C1C),
    onTertiaryContainer = Color(0xFFDADADA),
    background = Color(0xFF000000),
    onBackground = Color(0xFFDADADA),
    surface = Color(0xFF0E0E0E),
    onSurface = Color(0xFFDADADA),
    surfaceVariant = Color(0xFF1C1C1C),
    onSurfaceVariant = Color(0xFFACACAC),
    surfaceTint = Color(0xFF0E0E0E),
    inverseSurface = Color(0xFFDADADA),
    inverseOnSurface = Color(0xFF000000),
    outline = Color(0xFF262626),
    outlineVariant = Color(0xFF262626),
    surfaceBright = Color(0xFF1C1C1C),
    surfaceDim = Color(0xFF000000),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0E0E0E),
    surfaceContainer = Color(0xFF0E0E0E),
    surfaceContainerHigh = Color(0xFF1C1C1C),
    surfaceContainerHighest = Color(0xFF1C1C1C),
    error = Color(0xFFFF453A),
    onError = Color(0xFF000000),
    errorContainer = Color(0xFF2A1514),
    onErrorContainer = Color(0xFFFFDAD6),
)

internal val LightColorScheme = lightColorScheme(
    primary = Color(0xFF171717),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFECECEB),
    onPrimaryContainer = Color(0xFF171717),
    inversePrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF5F5F5F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFECECEB),
    onSecondaryContainer = Color(0xFF171717),
    tertiary = Color(0xFF087A3D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF0F0EF),
    onTertiaryContainer = Color(0xFF171717),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF171717),
    surface = Color(0xFFF7F7F6),
    onSurface = Color(0xFF171717),
    surfaceVariant = Color(0xFFF0F0EF),
    onSurfaceVariant = Color(0xFF5F5F5F),
    surfaceTint = Color(0xFFF7F7F6),
    inverseSurface = Color(0xFF171717),
    inverseOnSurface = Color(0xFFFFFFFF),
    outline = Color(0xFFDEDEDC),
    outlineVariant = Color(0xFFDEDEDC),
    surfaceBright = Color(0xFFF0F0EF),
    surfaceDim = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F7F6),
    surfaceContainer = Color(0xFFF7F7F6),
    surfaceContainerHigh = Color(0xFFF0F0EF),
    surfaceContainerHighest = Color(0xFFF0F0EF),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

// ── Typography ────────────────────────────────────────────────────────────────
private val AIRITypography = Typography(
    displaySmall   = TextStyle(fontWeight = FontWeight.Bold,     fontSize = 30.sp, lineHeight = 38.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 32.sp),
    headlineSmall  = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
    titleLarge     = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 26.sp, letterSpacing = (-0.2).sp),
    titleMedium    = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 24.sp),
    titleSmall     = TextStyle(fontWeight = FontWeight.Medium,   fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge      = TextStyle(fontWeight = FontWeight.Normal,   fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium     = TextStyle(fontWeight = FontWeight.Normal,   fontSize = 15.sp, lineHeight = 23.sp),
    bodySmall      = TextStyle(fontWeight = FontWeight.Normal,   fontSize = 13.sp, lineHeight = 19.sp),
    labelLarge     = TextStyle(fontWeight = FontWeight.Medium,   fontSize = 13.sp, lineHeight = 18.sp),
    labelMedium    = TextStyle(fontWeight = FontWeight.Medium,   fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.3.sp),
    labelSmall     = TextStyle(fontWeight = FontWeight.Medium,   fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 0.4.sp),
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Root theme composable.
 */
@Composable
fun AiriTheme(content: @Composable () -> Unit) {
    val context          = LocalContext.current
    val themePrefs       = ThemePreferences.get(context)
    val themeMode        by themePrefs.themeMode.collectAsState()
    val systemIsDark     = isSystemInDarkTheme()

    val colorScheme = when (themeMode) {
        ThemeMode.DARK   -> DarkColorScheme
        ThemeMode.LIGHT  -> LightColorScheme
        ThemeMode.SYSTEM -> if (systemIsDark) DarkColorScheme else LightColorScheme
        ThemeMode.AMOLED -> AmoledColorScheme
    }

    // Set before any child reads a token, so the first frame is already correct.
    AiriPalette.variant = when (colorScheme) {
        LightColorScheme -> AiriVariant.LIGHT
        AmoledColorScheme -> AiriVariant.AMOLED
        else -> AiriVariant.DARK
    }

    // The in-app mode can differ from the system mode, so the bars follow it here.
    val view = LocalView.current
    val window = context.findActivity()?.window
    if (window != null && !view.isInEditMode) {
        SideEffect {
            val light = colorScheme === LightColorScheme
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography  = AIRITypography,
        content     = content,
    )
}

/**
 * Static object to access theme tokens.
 */
object AiriTheme {
    val colorScheme: ColorScheme
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.colorScheme

    val typography: Typography
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.typography

    // Helper accessors for common tokens
    val background: Color @Composable @ReadOnlyComposable get() = colorScheme.background
    val surface: Color @Composable @ReadOnlyComposable get() = colorScheme.surface
    val surfaceVariant: Color @Composable @ReadOnlyComposable get() = colorScheme.surfaceVariant
    val onBackground: Color @Composable @ReadOnlyComposable get() = colorScheme.onBackground
    val onSurface: Color @Composable @ReadOnlyComposable get() = colorScheme.onSurface
    val onSurfaceVariant: Color @Composable @ReadOnlyComposable get() = colorScheme.onSurfaceVariant
    val primary: Color @Composable @ReadOnlyComposable get() = colorScheme.primary
    val outline: Color @Composable @ReadOnlyComposable get() = colorScheme.outline
    val error: Color @Composable @ReadOnlyComposable get() = colorScheme.error
}
