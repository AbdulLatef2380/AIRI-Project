package com.airi.assistant.ai

import com.airi.assistant.ai.CapabilityIntentDetector.Capability
import com.airi.assistant.domain.intent.CanonicalIntentClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArabicGenerationRequestTest {
    private fun generated(text: String) =
        CapabilityIntentDetector.detect(text).capabilities.filter { it.name.endsWith("_GENERATE") }.toSet()

    @Test
    fun everydayAndDialectWordingIsRecognisedAndNeverSimple() {
        mapOf(
            "قم بعمل صورة لميسي" to Capability.IMAGE_GENERATE,
            "قم برسم صورة قطة" to Capability.IMAGE_GENERATE,
            "أريد صورة لقطة" to Capability.IMAGE_GENERATE,
            "داير صورة لميسي" to Capability.IMAGE_GENERATE,
            "هل يمكنك عمل صورة؟" to Capability.IMAGE_GENERATE,
            "صمم شعار" to Capability.IMAGE_GENERATE,
            "عايز فيديو عن النيل" to Capability.VIDEO_GENERATE,
            "قم بعمل موقع لمطعمي" to Capability.WEBSITE_GENERATE,
            "عايز ملف وورد" to Capability.DOCUMENT_GENERATE,
        ).forEach { (text, capability) ->
            assertTrue(text, capability in generated(text))
            assertFalse(text, CanonicalIntentClassifier.classify(text).queryType == QueryType.SIMPLE)
        }
    }

    @Test
    fun questionsAboutExistingThingsDoNotForceGeneration() {
        listOf(
            "أريد موقع المطعم", "أريد عرض سعر", "هل تعمل الصور بشكل صحيح", "لماذا لا تعمل الصورة",
            "كيف أعمل صورة", "العمل على الموقع متأخر", "أريد الصورة التي أرسلتها", "حلل هذه الصورة",
        ).forEach { assertEquals(it, emptySet<Capability>(), generated(it)) }
    }

    @Test
    fun archiveAndProcessingRequestsTargetTheirTool() {
        assertEquals(setOf("compress_files"), ArtifactOperationIntent.requestedTools("أنشئ ملف zip للمشروع"))
        assertEquals(setOf("compress_files"), ArtifactOperationIntent.requestedTools("اضغط هذه الملفات"))
        assertEquals(setOf("process_image"), ArtifactOperationIntent.requestedTools("صغر الصورة"))
        assertEquals(setOf("process_video"), ArtifactOperationIntent.requestedTools("قص الفيديو"))
        assertEquals(emptySet<String>(), ArtifactOperationIntent.requestedTools("اضغط على الزر"))
        assertEquals(emptySet<String>(), ArtifactOperationIntent.requestedTools("unzipped folder"))
    }

    @Test
    fun resumeAndWordRequestsMakeADocument() {
        listOf("اعمل لي سيرة ذاتية", "جهزلي سي في", "صمم CV", "make me a resume", "حول هذا الى وورد", "هات لي ملف وورد").forEach {
            assertEquals(it, true, CapabilityIntentDetector.Capability.DOCUMENT_GENERATE in CapabilityIntentDetector.detect(it).capabilities)
        }
        listOf("اكتب نصائح عن السيرة الذاتية", "ما هي السيرة الذاتية؟", "resume the download").forEach {
            assertEquals(it, false, CapabilityIntentDetector.Capability.DOCUMENT_GENERATE in CapabilityIntentDetector.detect(it).capabilities)
        }
    }
}
