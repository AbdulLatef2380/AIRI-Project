package com.airi.assistant.ui.viewmodel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamCheckpointPolicyTest {
    @Test fun firstSaveIsAlwaysDue() = assertTrue(StreamCheckpointPolicy.isDue(0L, 1_000L))

    @Test fun savesAreSpacedByTheInterval() {
        assertFalse(StreamCheckpointPolicy.isDue(10_000L, 10_000L + StreamCheckpointPolicy.MIN_INTERVAL_MS - 1))
        assertTrue(StreamCheckpointPolicy.isDue(10_000L, 10_000L + StreamCheckpointPolicy.MIN_INTERVAL_MS))
    }
}
