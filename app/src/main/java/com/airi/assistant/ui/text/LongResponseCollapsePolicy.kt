package com.airi.assistant.ui.text

/**
 * Audit 5.7: a very long assistant reply is a single LazyColumn item, so it is measured in full
 * (there is no virtualization inside an item). For replies above [COLLAPSE_THRESHOLD_CHARS] the
 * UI shows a leading portion plus a "Show more" button; expanding restores the full text.
 *
 * The cut never lands inside a fenced code block (an unclosed fence would corrupt the Markdown
 * that follows) and prefers a paragraph boundary. Pure Kotlin so it can be unit-tested on the JVM.
 */
object LongResponseCollapsePolicy {
    const val COLLAPSE_THRESHOLD_CHARS = 12_000
    const val COLLAPSED_TARGET_CHARS = 8_000

    fun shouldCollapse(text: String): Boolean = text.length > COLLAPSE_THRESHOLD_CHARS

    /** Returns the visible prefix; the full [text] when it is not long enough to collapse. */
    fun collapsedPrefix(text: String): String {
        if (!shouldCollapse(text)) return text
        var limit = COLLAPSED_TARGET_CHARS
        // Do not split a surrogate pair (emoji) at the cut point.
        if (Character.isHighSurrogate(text[limit - 1])) limit -= 1

        // Walk lines up to the limit tracking whether we are inside a ``` fence, and remember the
        // last paragraph boundary (blank line) that sits outside any fence.
        var inFence = false
        var fenceStart = -1
        var lastSafeBoundary = -1
        var lastNewlineOutsideFence = -1
        var pos = 0
        while (pos < limit) {
            val end = text.indexOf('\n', pos).let { if (it == -1 || it >= limit) limit else it }
            val line = text.substring(pos, end)
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence
                if (inFence) fenceStart = pos
            }
            if (end < limit) {
                if (!inFence) {
                    lastNewlineOutsideFence = end
                    if (line.isBlank()) lastSafeBoundary = end
                }
            }
            pos = end + 1
        }

        // An open fence always wins: cutting inside it would corrupt the Markdown that follows.
        if (inFence && fenceStart > 0) return text.substring(0, fenceStart).trimEnd()
        val cut = when {
            lastSafeBoundary > 0 -> lastSafeBoundary
            lastNewlineOutsideFence > 0 -> lastNewlineOutsideFence
            else -> limit
        }
        // Guard: if the only safe cut is far too early, fall back to a plain line cut.
        val safeCut = if (inFence || cut < COLLAPSED_TARGET_CHARS / 4) limit else cut
        return text.substring(0, safeCut).trimEnd()
    }
}
