package com.airi.assistant.ui.run

/**
 * Whole-run replay: a read-only cursor over the run screen's feed (model calls and tool steps in
 * time order). It only reveals recorded rows; nothing is ever executed again.
 */
data class RunReplayState(
    /** Index of the newest revealed row. */
    val position: Int = 0,
    val playing: Boolean = false,
    /** Playback multiplier, one of [RunReplay.SPEEDS]. */
    val speed: Int = 1,
)

object RunReplay {
    val SPEEDS = listOf(1, 2, 4)
    private const val MIN_DELAY_MS = 350L
    private const val MAX_DELAY_MS = 1_600L

    fun clamp(state: RunReplayState, total: Int): RunReplayState =
        state.copy(position = state.position.coerceIn(0, (total - 1).coerceAtLeast(0)))

    fun seek(state: RunReplayState, position: Int, total: Int): RunReplayState =
        clamp(state.copy(position = position, playing = false), total)

    /** Play from here; pressing play on the last row starts again from the beginning. */
    fun togglePlay(state: RunReplayState, total: Int): RunReplayState = when {
        total <= 1 -> state.copy(position = 0, playing = false)
        state.playing -> state.copy(playing = false)
        state.position >= total - 1 -> state.copy(position = 0, playing = true)
        else -> state.copy(playing = true)
    }

    /** One playback tick; playback stops on the last row. */
    fun advance(state: RunReplayState, total: Int): RunReplayState {
        val next = clamp(state.copy(position = state.position + 1), total)
        return next.copy(playing = state.playing && next.position < total - 1)
    }

    fun cycleSpeed(state: RunReplayState): RunReplayState =
        state.copy(speed = SPEEDS[(SPEEDS.indexOf(state.speed) + 1) % SPEEDS.size])

    /**
     * Wait before revealing the next row: the recorded gap, bounded so a long model call does not
     * freeze the replay and a burst of events stays readable, then divided by the speed.
     */
    fun delayMs(currentTimestampMs: Long, nextTimestampMs: Long, speed: Int): Long {
        val gap = if (currentTimestampMs > 0L && nextTimestampMs > currentTimestampMs) {
            nextTimestampMs - currentTimestampMs
        } else MIN_DELAY_MS
        return gap.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS) / speed.coerceAtLeast(1)
    }

    /** Time since the run started at which the row was recorded; null for rows without a time. */
    fun offsetMs(rowTimestampMs: Long, runStartMs: Long): Long? =
        if (rowTimestampMs > 0L && runStartMs > 0L) (rowTimestampMs - runStartMs).coerceAtLeast(0L) else null
}

/** Event time of a feed row; 0 when unknown. */
val FeedItem.timestampMs: Long
    get() = when (this) {
        is FeedItem.Model -> item.timestampMs
        is FeedItem.Step -> row.timestampMs
    }
