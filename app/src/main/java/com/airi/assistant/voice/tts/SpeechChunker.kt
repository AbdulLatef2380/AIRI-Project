package com.airi.assistant.voice.tts

/**
 * Splits streamed response text into speakable chunks.
 *
 * ASCII punctuation is a boundary only when followed by whitespace, so decimals
 * ("3.14"), grouped numbers ("1,000") and URLs stay whole. Fenced code blocks
 * are held until closed and then dropped, so code is never read aloud.
 */
class SpeechChunker {
    private val buffer = StringBuilder()

    fun append(delta: String): List<String> {
        buffer.append(delta)
        val chunks = mutableListOf<String>()
        while (true) {
            val fence = buffer.indexOf(FENCE)
            if (fence == 0) {
                val close = buffer.indexOf(FENCE, FENCE.length)
                if (close < 0) break
                buffer.delete(0, close + FENCE.length)
                continue
            }
            var end = boundary(if (fence > 0) fence else buffer.length)
            if (end < 0 && fence > 0) end = fence - 1
            if (end < 0) break
            chunks += buffer.substring(0, end + 1)
            buffer.delete(0, end + 1)
        }
        return chunks
    }

    /** Returns the unterminated tail; an unclosed code block is discarded. */
    fun flush(): String {
        val tail = if (buffer.startsWith(FENCE)) "" else buffer.toString()
        buffer.setLength(0)
        return tail
    }

    fun reset() {
        buffer.setLength(0)
    }

    private fun boundary(limit: Int): Int {
        for (i in 0 until limit) {
            val c = buffer[i]
            if (c in ALWAYS) return i
            if (c in BEFORE_SPACE && i + 1 < buffer.length && buffer[i + 1].isWhitespace()) return i
        }
        if (limit >= SOFT_LIMIT) {
            for (i in SOFT_LIMIT - 1 downTo MIN_SOFT_CHUNK) {
                if (buffer[i] == ' ') return i
            }
        }
        return -1
    }

    private companion object {
        const val FENCE = "```"
        const val ALWAYS = "\n؟،؛。"
        const val BEFORE_SPACE = ".!?,"
        const val SOFT_LIMIT = 80
        const val MIN_SOFT_CHUNK = 20
    }
}
