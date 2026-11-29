package com.airi.assistant.ui.text

/**
 * Splits a streaming reply into a stable prefix and a still-growing tail (audit 5.2).
 *
 * The stable prefix ends at the last blank line or closed code fence that is not inside an open
 * fence. It only changes when a block completes, so the full Markdown/planner pipeline runs once
 * per block instead of once per token; only the short tail is re-rendered while streaming.
 */
object StreamingTextSplitter {

    data class Split(val stable: String, val tail: String)

    fun split(text: String): Split {
        if (text.isEmpty()) return Split("", "")
        var boundary = 0
        var inFence = false
        var lineStart = 0
        val n = text.length
        while (lineStart < n) {
            val nl = text.indexOf('\n', lineStart)
            if (nl < 0) break // last line has no terminator yet: it belongs to the tail
            val lineEnd = nl // exclusive
            val trimmed = trimmedRange(text, lineStart, lineEnd)
            val isFence = text.startsWith("```", trimmed.first) && trimmed.first < lineEnd
            if (isFence) {
                inFence = !inFence
                if (!inFence) boundary = nl + 1
            } else if (!inFence && trimmed.first >= trimmed.second) {
                boundary = nl + 1 // blank line outside a fence
            }
            lineStart = nl + 1
        }
        return Split(text.substring(0, boundary), text.substring(boundary))
    }

    /** Returns [start, end) of the line without leading/trailing whitespace. */
    private fun trimmedRange(text: String, start: Int, end: Int): Pair<Int, Int> {
        var a = start
        var b = end
        while (a < b && text[a].isWhitespace()) a++
        while (b > a && text[b - 1].isWhitespace()) b--
        return a to b
    }
}
