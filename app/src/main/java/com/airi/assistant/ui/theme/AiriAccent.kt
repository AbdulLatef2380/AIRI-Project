package com.airi.assistant.ui.theme

/**
 * Accent colours the person can pick. [dark] sits on the dark and AMOLED surfaces, [light] is the
 * deeper shade used on white. [NEUTRAL] is the default: white on dark, near-black on light.
 */
enum class AiriAccent(val dark: Long, val light: Long) {
    NEUTRAL(0xFFFFFFFF, 0xFF171717),
    BLUE(0xFF6EA8FE, 0xFF1D5FD0),
    CYAN(0xFF4CC9F0, 0xFF00708F),
    GREEN(0xFF3ECF6E, 0xFF0B7A3B),
    LIME(0xFFBEE04A, 0xFF4D7000),
    YELLOW(0xFFFFD43B, 0xFF8A6100),
    ORANGE(0xFFFF9248, 0xFFAD4700),
    PINK(0xFFFF6FAE, 0xFFB8246A),
    MAGENTA(0xFFE27BE2, 0xFF9B2D9B),
    VIOLET(0xFFA99CFF, 0xFF5B45C9),
}
