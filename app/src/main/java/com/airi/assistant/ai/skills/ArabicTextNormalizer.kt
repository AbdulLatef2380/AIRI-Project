package com.airi.assistant.ai.skills

/**
 * Small, dependency-free text normalisation for matching user text against skill names, phrases
 * and UI labels (audit 1.6, 10.2). Android-free so it can be unit-tested on the JVM.
 */
object ArabicTextNormalizer {

    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")
    // Arabic diacritics (tashkeel), superscript alef, tatweel.
    private val STRIP = Regex("[\\u064B-\\u065F\\u0670\\u0640]")

    /** Lowercase, drop diacritics/tatweel, unify alef forms, alef maqsura and ta marbuta. */
    fun normalize(text: String): String =
        STRIP.replace(text.lowercase(), "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace('ى', 'ي')
            .replace('ة', 'ه')

    /** Words made of letters/digits in any script. */
    fun words(text: String): List<String> = text.split(SPLIT).filter { it.isNotEmpty() }

    /** True when [needle] occurs in [haystack] bounded by non letter/digit characters. */
    fun containsAtWordBoundary(haystack: String, needle: String): Boolean {
        if (needle.isBlank()) return false
        var from = 0
        while (true) {
            val i = haystack.indexOf(needle, from)
            if (i < 0) return false
            val before = if (i == 0) ' ' else haystack[i - 1]
            val afterIdx = i + needle.length
            val after = if (afterIdx >= haystack.length) ' ' else haystack[afterIdx]
            if (!before.isLetterOrDigit() && !after.isLetterOrDigit()) return true
            from = i + 1
        }
    }
}
