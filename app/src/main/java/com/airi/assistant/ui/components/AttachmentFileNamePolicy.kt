package com.airi.assistant.ui.components

enum class FileNameDirection { LTR, RTL }

/**
 * A file name prepared for display. The [stem] may be shortened with an ellipsis by the
 * renderer; the [extension] never is, so the type stays readable at any width.
 */
data class DisplayFileName(
    val stem: String,
    /** Without the leading dot; empty when the name has no valid extension. */
    val extension: String,
    /** Paragraph direction of the whole name, decided by its first strong character. */
    val direction: FileNameDirection,
) {
    val extensionWithDot: String get() = if (extension.isEmpty()) "" else ".$extension"
}

/**
 * Pure display rules for attachment file names (Arabic, English and mixed).
 *
 * - The direction comes from the first strong character, never from the presence of a dot.
 * - The extension is split off so it is drawn as its own always-LTR run and cannot be
 *   reordered by, or truncated together with, the stem.
 * - Invisible bidi controls (RLO/LRO/isolates/marks) are dropped, so a crafted name such as
 *   "photo\u202Egpj.exe" cannot visually fake another extension. Joiners (ZWNJ/ZWJ) are kept
 *   because Arabic/Persian shaping needs them.
 */
object AttachmentFileNamePolicy {
    const val MAX_EXTENSION_LENGTH = 12

    fun parse(rawName: String): DisplayFileName {
        val name = sanitize(rawName)
        val direction = direction(name)
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot >= name.length - 1) return DisplayFileName(name, "", direction)
        val extension = name.substring(dot + 1)
        val valid = extension.length <= MAX_EXTENSION_LENGTH && extension.all { it.isLetterOrDigit() }
        return if (valid) DisplayFileName(name.substring(0, dot), extension, direction)
        else DisplayFileName(name, "", direction)
    }

    /** First strong character wins; names with no strong character (e.g. "2026") are LTR. */
    fun direction(text: String): FileNameDirection {
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            when (Character.getDirectionality(codePoint)) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return FileNameDirection.RTL
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return FileNameDirection.LTR
                else -> Unit
            }
            index += Character.charCount(codePoint)
        }
        return FileNameDirection.LTR
    }

    fun sanitize(name: String): String =
        buildString(name.length) { name.forEach { ch -> if (!isHiddenControl(ch)) append(ch) } }.trim()

    private fun isHiddenControl(ch: Char): Boolean =
        Character.isISOControl(ch) ||
            ch == '\u061C' ||
            ch in '\u200E'..'\u200F' ||
            ch in '\u202A'..'\u202E' ||
            ch in '\u2066'..'\u2069'
}
