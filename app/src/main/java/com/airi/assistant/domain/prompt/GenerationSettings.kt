package com.airi.assistant.domain.prompt

import com.airi.assistant.profile.UserPreferences

/**
 * Single translation point from the user's persona settings (audit 3.1 / 3.3) to what actually
 * reaches the model: sampling temperature, response-length style code, and prompt hints.
 *
 * [UserPreferences] is the only store; nothing else keeps its own copy of these three values.
 * Pure Kotlin, so it is covered by plain JVM unit tests.
 */
object GenerationSettings {
    const val MIN_TEMPERATURE = 0.1f
    const val MAX_TEMPERATURE = 1.0f
    const val MAX_PERSONA_NAME_CHARS = 30
    const val DEFAULT_PERSONA_NAME = "AIRI"

    /** What the generation path needs, copied out of [UserPreferences]. */
    data class Snapshot(
        val tone: UserPreferences.Tone = UserPreferences.Tone.BALANCED,
        val length: UserPreferences.Length = UserPreferences.Length.ADAPTIVE,
        val creativity: Float = 0.7f,
        val personaName: String = DEFAULT_PERSONA_NAME,
    )

    fun snapshotOf(p: UserPreferences) = Snapshot(
        tone = p.airiPersonaTone,
        length = p.airiResponseLength,
        creativity = p.airiCreativityLevel,
        personaName = p.airiPersonaName,
    )

    /**
     * Creativity 0..1 -> temperature. Plain answers use the full range; when tools are offered the
     * ceiling drops to 0.5 because tool-call JSON degrades quickly at high temperature. The
     * default creativity (0.7) gives ~0.73 for chat and ~0.38 with tools, close to the previous
     * behaviour (0.3 hard-coded in the agent loop).
     */
    fun temperatureFor(creativity: Float, hasTools: Boolean): Float {
        val c = if (creativity.isNaN()) 0.7f else creativity.coerceIn(0f, 1f)
        val t = if (hasTools) 0.1f + 0.4f * c else MIN_TEMPERATURE + (MAX_TEMPERATURE - MIN_TEMPERATURE) * c
        return (Math.round(t * 100f) / 100f)
    }

    /** Inverse of the no-tools mapping, used by the temperature sliders. */
    fun creativityFor(temperature: Float): Float =
        ((temperature - MIN_TEMPERATURE) / (MAX_TEMPERATURE - MIN_TEMPERATURE)).coerceIn(0f, 1f)

    /** Style code understood by PromptService ("concise" | "balanced" | "detailed"). */
    fun styleCode(length: UserPreferences.Length): String = when (length) {
        UserPreferences.Length.CONCISE -> "concise"
        UserPreferences.Length.DETAILED -> "detailed"
        UserPreferences.Length.ADAPTIVE -> "balanced"
    }

    fun lengthFor(styleCode: String?): UserPreferences.Length = when (styleCode) {
        "concise" -> UserPreferences.Length.CONCISE
        "detailed" -> UserPreferences.Length.DETAILED
        else -> UserPreferences.Length.ADAPTIVE
    }

    /** Persona name safe to place in a prompt: no control characters or newlines, bounded length. */
    fun sanitizePersonaName(raw: String): String =
        raw.filter { !it.isISOControl() }.replace(Regex("[\"\\\\<>`]"), "").trim().take(MAX_PERSONA_NAME_CHARS)

    /**
     * Prompt hint for tone and persona name. Empty for the defaults so existing users see no prompt
     * change. It is style guidance only and never overrides safety or tool rules.
     */
    fun personaHint(s: Snapshot): String {
        val lines = mutableListOf<String>()
        when (s.tone) {
            UserPreferences.Tone.FORMAL -> lines += "Use a formal, professional tone."
            UserPreferences.Tone.CASUAL -> lines += "Use a relaxed, conversational tone."
            UserPreferences.Tone.PLAYFUL -> lines += "Use a warm, light and playful tone, without hurting clarity."
            UserPreferences.Tone.BALANCED -> Unit
        }
        val name = sanitizePersonaName(s.personaName)
        if (name.isNotBlank() && !name.equals(DEFAULT_PERSONA_NAME, ignoreCase = true)) {
            lines += "The user calls you \"$name\"; answer to that name. This changes only how you are addressed."
        }
        return if (lines.isEmpty()) "" else lines.joinToString(separator = "\n", prefix = "\n")
    }
}
