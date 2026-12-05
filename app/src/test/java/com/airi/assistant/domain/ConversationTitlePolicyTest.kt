package com.airi.assistant.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationTitlePolicyTest {
    @Test fun arabicCodingFixUsesActionNotOnlyTechnologyKeyword() {
        assertEquals("إصلاح خطأ برمجي", ConversationTitlePolicy.generate("أريد منك إصلاح مشكلة Gradle في AIRI"))
    }

    @Test fun englishWebsiteRequestKeepsTaskLanguage() {
        assertEquals("Create a website", ConversationTitlePolicy.generate("Please create a website for my portfolio"))
    }

    @Test fun createImageIsNotLabeledAsImageAnalysis() {
        assertEquals("إنشاء صورة", ConversationTitlePolicy.generate("أنشئ صورة لشعار شركة"))
    }

    @Test fun analyzeImageKeepsAnalysisIntent() {
        assertEquals("تحليل صورة", ConversationTitlePolicy.generate("حلل هذه الصورة"))
    }

    @Test fun createPdfIsNotLabeledAsFileAnalysis() {
        assertEquals("إنشاء ملف PDF", ConversationTitlePolicy.generate("أنشئ فاتورة PDF"))
    }

    @Test fun explainGithubIsNotLabeledAsRepositoryTask() {
        assertEquals("Explain GitHub", ConversationTitlePolicy.generate("Explain GitHub Actions to me"))
    }

    @Test fun codeReviewIsDistinctFromCodingFix() {
        assertEquals("Review code", ConversationTitlePolicy.generate("Please review this Kotlin code"))
    }

    @Test fun attachmentMarkerDoesNotBecomeTheIntent() {
        val context = ConversationTitleContext(
            firstUserRequest = "[image: company-logo.png]",
            attachments = listOf(ConversationAttachmentSummary("image/png", "company-logo.png")),
        )
        assertEquals("مرفق صورة", ConversationTitlePolicy.generate(context))
        assertFalse(ConversationTitlePolicy.isMeaningfulTitleSource("[image: company-logo.png]"))
    }

    @Test fun urlHeavyPromptDoesNotPersistTheUrl() {
        val title = ConversationTitlePolicy.generate("حلل هذا الرابط https://example.com/a/very/long/path?token=secret")
        assertFalse(title.contains("http"))
        assertTrue(title.length <= 60)
    }

    @Test fun longInputIsBoundedAndMarkdownIsRemoved() {
        val title = ConversationTitlePolicy.generate("# ${"word ".repeat(50)}")
        assertTrue(title.length <= 60)
        assertFalse(title.contains('#'))
    }

    @Test fun blankInputUsesSafeFallback() {
        assertEquals("محادثة جديدة", ConversationTitlePolicy.generate("   "))
    }

    @Test fun greetingGetsSemanticTitle() {
        assertEquals("تبادل تحايا", ConversationTitlePolicy.generate("مرحباً يا AIRI"))
    }

    @Test fun greetingGetsMonochromeSemanticIconKey() {
        assertEquals("greeting", ConversationTitlePolicy.iconKey("Hello, how are you?"))
        assertEquals("code", ConversationTitlePolicy.iconKey("اقرأ هذا المستودع في GitHub"))
    }
}
