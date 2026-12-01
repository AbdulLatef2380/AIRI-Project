package com.airi.assistant.ui.generative

/**
 * Cleans model-provided text before it reaches a native control or a staged
 * action prompt.
 *
 * The compiler already guarantees *shape* (types, limits, ids). This object
 * guarantees *content hygiene*: characters that are invisible or that reorder
 * what the user reads are removed, because they are the usual carriers of
 * spoofing ("Approve" displayed while other text is sent) and of hidden
 * prompt-injection payloads (Unicode "tag" characters, zero-width runs).
 *
 * Deliberately kept: ZWNJ/ZWJ (needed by Persian, Indic scripts and emoji
 * sequences), LRM/RLM/ALM marks (needed by mixed Arabic/Latin text) and the
 * soft hyphen.
 */
internal object GenerativeUiTextSanitizer {
    private const val ELLIPSIS = '…'

    /** Removes unsafe code points and normalises line breaks to `\n`. */
    fun clean(value: String): String {
        if (value.isEmpty()) return value
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            index += Character.charCount(codePoint)
            when {
                codePoint == '\n'.code -> out.append('\n')
                codePoint == '\r'.code -> if (index >= value.length || value[index] != '\n') out.append('\n')
                codePoint == '\t'.code -> out.append(' ')
                codePoint == 0x2028 || codePoint == 0x2029 -> out.append('\n')
                isDropped(codePoint) -> Unit
                else -> out.appendCodePoint(codePoint)
            }
        }
        return out.toString()
    }

    /**
     * Shortens [value] to at most [max] UTF-16 units, appending an ellipsis so a
     * truncated string is never mistaken for the complete one. A surrogate pair
     * (emoji, rare CJK) is never split.
     */
    fun truncate(value: String, max: Int): String {
        if (value.length <= max) return value
        if (max <= 1) return value.take(max.coerceAtLeast(0))
        var end = max - 1
        if (Character.isHighSurrogate(value[end - 1])) end--
        return value.substring(0, end).trimEnd() + ELLIPSIS
    }

    /** Plain bounded prefix without an ellipsis, for machine values. Never splits a surrogate pair. */
    fun takeSafely(value: String, max: Int): String {
        if (value.length <= max) return value
        if (max <= 0) return ""
        var end = max
        if (Character.isHighSurrogate(value[end - 1])) end--
        return value.substring(0, end)
    }

    /**
     * Folds text for keyword matching: lower case, Arabic diacritics and tatweel
     * removed, alef/ya/ta-marbuta variants unified, separators turned into spaces.
     */
    fun foldForMatching(value: String): String {
        val out = StringBuilder(value.length)
        for (ch in value.lowercase()) {
            when (ch) {
                in 'ً'..'ْ', 'ـ' -> Unit
                'أ', 'إ', 'آ' -> out.append('ا')
                'ى' -> out.append('ي')
                'ة' -> out.append('ه')
                '_', '-', '.' -> out.append(' ')
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    private fun isDropped(codePoint: Int): Boolean =
        codePoint < 0x20 ||
            codePoint in 0x7F..0x9F ||
            codePoint in 0xD800..0xDFFF || // unpaired surrogate (valid pairs arrive as one supplementary code point)
            codePoint == 0x180E ||
            codePoint == 0x200B || // zero width space
            codePoint in 0x202A..0x202E || // bidi embeddings and overrides
            codePoint in 0x2060..0x2064 || // word joiner and invisible operators
            codePoint in 0x2066..0x2069 || // bidi isolates
            codePoint == 0xFEFF ||
            codePoint in 0xFFF9..0xFFFB ||
            codePoint == 0xFFFE || codePoint == 0xFFFF ||
            codePoint in 0xE0000..0xE007F // Unicode "tag" characters (invisible text smuggling)
}
