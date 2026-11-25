package com.airi.assistant.domain.customskill

import java.util.Locale

/** Validation for persisted, text-only custom skills; deliberately grants no runtime capabilities. */
object LocalInstructionSkillPolicy {
    val categories: Set<String> = setOf(
        "UTILITY", "SEARCH", "PRODUCTIVITY", "COMMUNICATION", "AI", "DEVELOPER",
        "MEDIA", "DOCUMENTS", "CREATIVE", "GAMES", "SYSTEM", "OTHER",
    )

    fun isValid(
        name: String,
        description: String,
        instructions: String,
        category: String?,
        triggerPhrases: List<String>?,
    ): Boolean = name.trim().length in 3..80 &&
        description.trim().length in 10..500 &&
        instructions.trim().length in 20..5_000 &&
        category?.trim()?.uppercase(Locale.ROOT)?.let { it in categories } == true &&
        triggerPhrases.orEmpty().size <= 12 &&
        triggerPhrases.orEmpty().all { it.trim().length in 1..120 }
}
