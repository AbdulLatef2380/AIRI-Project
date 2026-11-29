package com.airi.assistant.ai.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArabicTextNormalizerTest {
    @Test fun arabicWordsSurviveSplitting() {
        assertEquals(listOf("لخص", "هذا", "المستند"), ArabicTextNormalizer.words("لخص هذا، المستند!"))
    }

    @Test fun normalizesAlefDiacriticsAndTaMarbuta() {
        assertEquals(ArabicTextNormalizer.normalize("أرسل"), ArabicTextNormalizer.normalize("ارسل"))
        assertEquals(ArabicTextNormalizer.normalize("مُهِمَّة"), ArabicTextNormalizer.normalize("مهمه"))
    }

    @Test fun wordBoundaryAvoidsFalseMatches() {
        assertTrue(ArabicTextNormalizer.containsAtWordBoundary("please ok this", "ok"))
        assertFalse(ArabicTextNormalizer.containsAtWordBoundary("open facebook", "ok"))
        assertFalse(ArabicTextNormalizer.containsAtWordBoundary("anything", ""))
    }
}
