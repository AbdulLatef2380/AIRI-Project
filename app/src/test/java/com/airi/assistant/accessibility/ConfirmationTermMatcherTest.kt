package com.airi.assistant.accessibility

import com.airi.assistant.accessibility.security.AccessibilityActionGateway
import com.airi.assistant.accessibility.security.ConfirmationTermMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmationTermMatcherTest {

    @Test
    fun realArabicButtonLabelsRequireConfirmation() {
        listOf("إرسال", "ارسال", "حذف", "حذف الحساب", "ادفع الآن", "تأكيد الطلب", "شراء", "تحويل", "نشر",
            "إلغاء الاشتراك", "تسجيل الخروج", "الحذف", "وإرسال", "دفع").forEach {
            assertTrue("should require confirmation: $it", ConfirmationTermMatcher.matches(it))
        }
    }

    @Test
    fun diacriticsAndTatweelAreIgnored() {
        assertTrue(ConfirmationTermMatcher.matches("إِرْسَال"))
        assertTrue(ConfirmationTermMatcher.matches("حـذف"))
    }

    @Test
    fun spanishAndChineseLabelsRequireConfirmation() {
        listOf("Enviar", "ENVIAR", "Eliminar cuenta", "Cerrar sesión", "Pagar ahora", "发送", "删除", "立即支付", "确认订单")
            .forEach { assertTrue("should require confirmation: $it", ConfirmationTermMatcher.matches(it)) }
    }

    @Test
    fun neutralLabelsDoNotRequireConfirmation() {
        listOf("", "   ", "مرحبا", "الرئيسية", "الإعدادات", "Inicio", "首页", "Back").forEach {
            assertFalse("should not require confirmation: $it", ConfirmationTermMatcher.matches(it))
        }
    }

    @Test
    fun partialWordInsideLongerWordDoesNotMatch() {
        // "حذفر" is not "حذف"; tokens are matched whole, not as substrings.
        assertFalse(ConfirmationTermMatcher.matches("بحذفرة"))
    }

    @Test
    fun gatewayUsesMatcherForNodeLabelsAndRequests() {
        assertTrue(AccessibilityActionGateway.labelRequiresConfirmation("إرسال"))
        val d = AccessibilityActionGateway.authorize("com.example.chat", "click", "حذف")
        assertEquals(AccessibilityActionGateway.Decision.NeedsConfirmation::class, d::class)
    }
}
