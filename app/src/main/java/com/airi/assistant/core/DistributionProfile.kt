package com.airi.assistant.core

import com.airi.assistant.BuildConfig

/**
 * Distribution is a build-time security boundary, not a user preference.
 * Play is the fail-closed default; Accessibility automation is Direct-only.
 */
object DistributionProfile {
    enum class Kind { PLAY, DIRECT }

    val kind: Kind
        get() = when (BuildConfig.AIRI_DISTRIBUTION.trim().lowercase()) {
            "direct" -> Kind.DIRECT
            else -> Kind.PLAY
        }

    val isPlay: Boolean get() = kind == Kind.PLAY
    val isDirect: Boolean get() = kind == Kind.DIRECT

    /** True only when both the build profile and generated manifest policy allow it. */
    val accessibilityAutomationEnabled: Boolean
        get() = isDirect && BuildConfig.ACCESSIBILITY_AUTOMATION_ENABLED

    fun accessibilityDisabledMessage(): String =
        "Accessibility automation is disabled for the Play distribution; use a native action or user handoff."
}
