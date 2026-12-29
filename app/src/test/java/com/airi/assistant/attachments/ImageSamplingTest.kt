package com.airi.assistant.attachments

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageSamplingTest {
    @Test fun cameraPhoto_isNotDecodedAtFullResolution() {
        assertEquals(2, ImageSampling.sampleSize(4000, 2048))
    }

    @Test fun moderatelyLargeImage_keepsDetail() {
        assertEquals(1, ImageSampling.sampleSize(3000, 2048))
    }

    @Test fun hugeImage_staysWithinTheCap() {
        assertEquals(4, ImageSampling.sampleSize(12000, 2048))
    }
}
