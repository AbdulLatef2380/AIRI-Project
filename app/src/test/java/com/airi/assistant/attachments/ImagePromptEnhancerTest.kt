package com.airi.assistant.attachments

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImagePromptEnhancerTest {
    @Test fun keepsUserSubjectAndAddsContemporaryArtDirection() {
        val result = ImagePromptEnhancer.enhance("A red fox in a winter forest")

        assertTrue(result.startsWith("A red fox in a winter forest"))
        assertTrue(result.contains("contemporary masterwork"))
        assertTrue(result.contains("polished digital painting"))
        assertTrue(result.contains("cinematic but natural lighting"))
        assertTrue(result.contains("Avoid blurry details"))
    }

    @Test fun followsTheChosenStyle() {
        assertTrue(ImagePromptEnhancer.enhance("A fox\nStyle: Realistic").contains("photorealistic photograph"))
        assertTrue(ImagePromptEnhancer.enhance("قطة\nالأسلوب: رسم").contains("hand-drawn illustration"))
        assertTrue(ImagePromptEnhancer.enhance("A fox\nStyle: 3D").contains("3D render"))
        assertFalse(ImagePromptEnhancer.enhance("A watercolor fox").contains("Art direction"))
    }

    @Test fun keepsLogosWhenALogoIsRequested() {
        assertFalse(ImagePromptEnhancer.enhance("شعار لمقهى").contains("logos"))
    }

    @Test fun trimsPromptAndRejectsBlankInput() {
        assertTrue(ImagePromptEnhancer.enhance("  portrait of a navigator  ").startsWith("portrait of a navigator"))

        try {
            ImagePromptEnhancer.enhance("   ")
            throw AssertionError("Expected blank prompt to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("must not be blank"))
        }
    }
}
