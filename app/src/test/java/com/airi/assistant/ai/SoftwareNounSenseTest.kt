package com.airi.assistant.ai

import com.airi.assistant.ai.CapabilityIntentDetector.Capability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftwareNounSenseTest {
    private fun caps(text: String) = CapabilityIntentDetector.detect(text).capabilities

    @Test
    fun theOtherDeliverableOwnsTheRequest() {
        mapOf(
            "أنشئ عرضاً عن برنامج الفعالية" to Capability.PRESENTATION_GENERATE,
            "صمم صورة لبرنامج الولاء" to Capability.IMAGE_GENERATE,
            "صمم موقعا للبرنامج التدريبي" to Capability.WEBSITE_GENERATE,
            "صمم صورة لتطبيقنا" to Capability.IMAGE_GENERATE,
            "create a presentation about our training program" to Capability.PRESENTATION_GENERATE,
            "design a logo for my app" to Capability.IMAGE_GENERATE,
        ).forEach { (text, wanted) -> assertEquals(text, setOf(wanted), caps(text)) }
    }

    @Test
    fun aScheduleIsNotSoftware() {
        listOf("اعمل لي برنامج تدريبي للجيم", "اكتب برنامج الحفل", "create a training program for me")
            .forEach { assertFalse(it, CodingTaskDetector.isCodingTask(it)) }
    }

    @Test
    fun softwareRequestsStillMatch() {
        listOf("صمم لي برنامج لإدارة المهام", "اكتب برنامج تدريبي بلغة python", "make a video editing app in kotlin")
            .forEach { assertTrue(it, CodingTaskDetector.isCodingTask(it)) }
        assertTrue(Capability.APP_GENERATE in caps("أنشئ موقع مع تطبيق"))
    }
}
