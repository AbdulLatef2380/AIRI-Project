package com.airi.assistant.attachments

/** Decode sampling for [MediaArtifactService.processImage], pure so it is JVM-testable. */
internal object ImageSampling {
    /** Power of two that keeps the decoded long side at most 1.5 x [maxDimension]. */
    fun sampleSize(longSide: Int, maxDimension: Int): Int {
        var sample = 1
        while (longSide / sample > maxDimension * 3 / 2) sample *= 2
        return sample
    }
}
