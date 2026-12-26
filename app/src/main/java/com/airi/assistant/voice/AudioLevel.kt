package com.airi.assistant.voice

import kotlin.math.sqrt

/** Perceptual-ish loudness of a PCM-16 frame, 0 (silence) to 1. */
object AudioLevel {
    fun of(samples: ShortArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        for (s in samples) sum += s.toDouble() * s
        val rms = sqrt(sum / samples.size) / Short.MAX_VALUE
        // Speech sits well below full scale; the square root lifts quiet voices.
        return (sqrt(rms) * 1.8).coerceIn(0.0, 1.0).toFloat()
    }
}
