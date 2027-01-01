package com.airi.assistant.attachments

/** The part of a media file to keep, in microseconds. */
data class MediaTrimRange(val startUs: Long, val endUs: Long) {
    fun describe(): String =
        "${startUs / 1000}–" + if (endUs == Long.MAX_VALUE) "end" else "${endUs / 1000} ms"

    companion object {
        /** [durationMs] is null or zero when the container does not record its length. */
        fun of(startMs: Long, endMs: Long?, durationMs: Long?): MediaTrimRange {
            require(startMs >= 0L) { "Start time must not be negative" }
            val duration = durationMs?.takeIf { it > 0L }
            val end = listOfNotNull(endMs, duration).minOrNull()
            require(end == null || end > startMs) { "The requested range is empty" }
            return MediaTrimRange(startMs * 1000L, end?.times(1000L) ?: Long.MAX_VALUE)
        }
    }
}
