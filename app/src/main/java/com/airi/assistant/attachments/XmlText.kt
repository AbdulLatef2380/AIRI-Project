package com.airi.assistant.attachments

/**
 * Shared XML text helpers for every package writer (OOXML, ODF, EPUB).
 *
 * XML 1.0 forbids most C0 control characters and unpaired surrogates. A model
 * can emit them, and a single one makes a whole DOCX/PPTX/ODF part unreadable,
 * so they are removed before escaping instead of being written into the file.
 */
internal object XmlText {
    /** Removes characters that cannot appear in an XML 1.0 document. */
    fun sanitize(value: String): String {
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val c = value[index]
            if (Character.isHighSurrogate(c)) {
                if (index + 1 < value.length && Character.isLowSurrogate(value[index + 1])) {
                    out.append(c).append(value[index + 1])
                    index++
                }
            } else if (!Character.isLowSurrogate(c) && isXmlChar(c)) {
                out.append(c)
            }
            index++
        }
        return out.toString()
    }

    private fun isXmlChar(c: Char): Boolean =
        c == '\t' || c == '\n' || c == '\r' ||
            (c in ' '..'\uD7FF') || (c in '\uE000'..'\uFFFD')

    /** Sanitizes and escapes text for element content and attribute values. */
    fun escape(value: String): String = sanitize(value)
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    /** True when the first strongly-directional letter of [value] is right-to-left. */
    fun isRtl(value: String): Boolean {
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            if (Character.isLetter(codePoint)) {
                val direction = Character.getDirectionality(codePoint)
                return direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                    direction == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
            }
            index += Character.charCount(codePoint)
        }
        return false
    }

    /** BCP-47 tag for an RTL paragraph: Hebrew letters map to he-IL, other RTL scripts to ar-SA. */
    fun rtlLanguage(value: String): String {
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            if (Character.isLetter(codePoint)) {
                return if (Character.UnicodeBlock.of(codePoint) == Character.UnicodeBlock.HEBREW) "he-IL" else "ar-SA"
            }
            index += Character.charCount(codePoint)
        }
        return "ar-SA"
    }

    /** UTC timestamp in the W3CDTF form required by OPC core properties and EPUB `dcterms:modified`. */
    fun nowW3c(): String = java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()
}
