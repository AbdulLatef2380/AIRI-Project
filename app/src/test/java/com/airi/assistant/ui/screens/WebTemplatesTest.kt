package com.airi.assistant.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebTemplatesTest {
    @Test
    fun everyTemplateIsASelfContainedRtlPage() {
        assertEquals(36, WebTemplates.all.map { it.name }.toSet().size)
        WebTemplates.all.forEach {
            val page = it.html()
            assertTrue(page.contains("dir=\"rtl\""))
            assertFalse(page.contains("<script"))
            assertFalse(page.contains("src="))
        }
    }

    @Test
    fun everyTemplateIsTranslatedAndKeepsItsId() {
        listOf("en", "es", "zh").forEach { language ->
            WebTemplates.of(language).zip(WebTemplates.all).forEach { (shown, source) ->
                assertEquals(source.id, shown.id)
                assertEquals(language, shown.language)
                assertEquals(source.sections.map { it.second.size }, shown.sections.map { it.second.size })
                assertTrue(shown.html().contains("dir=\"ltr\""))
            }
        }
    }

    @Test
    fun everyCategoryHasTemplatesAndBriefsNameTheColor() {
        assertEquals(TemplateCategory.entries.toSet(), WebTemplates.all.map { it.category }.toSet())
        WebTemplates.all.forEach { assertTrue(it.brief.contains(it.color)) }
    }

    @Test
    fun ownerChoicesReachThePageAndTheBrief() {
        val cafe = WebTemplates.all.first { it.name == "مقهى" }.customised("  ركن <القهوة>\n ", "#1D4ED8")
        val page = cafe.html("966500000000")
        assertTrue(page.contains("ركن &lt;القهوة&gt;"))
        assertFalse(page.contains("<القهوة>"))
        assertTrue(page.contains("--c:#1D4ED8"))
        assertTrue(page.contains("https://wa.me/966500000000\""))
        assertTrue(cafe.brief.contains("#1D4ED8"))
    }

    @Test
    fun ownerHeadlineReplacesTheTemplates() {
        val source = WebTemplates.all.first()
        val page = source.customised("", "", "  Fresh <today>  ").html()
        assertTrue(page.contains("Fresh &lt;today&gt;"))
        assertEquals(source.tagline, source.customised("", "", " ").tagline)
    }

    @Test
    fun blankOrUnknownChoicesKeepTheTemplate() {
        WebTemplates.all.forEach {
            assertEquals(it, it.customised(" ", "red;}body{display:none"))
            assertTrue(it.color in WebTemplates.colors || it.color.startsWith("#"))
        }
    }

    @Test
    fun phoneNumbersBecomeInternationalDigitsOrAreRefused() {
        assertEquals("", SitePhone.normalize("  "))
        assertEquals("966500000000", SitePhone.normalize("+966 50 000 0000"))
        assertEquals("966500000000", SitePhone.normalize("00966-500000000"))
        assertEquals("966500000000", SitePhone.normalize("٩٦٦٥٠٠٠٠٠٠٠٠"))
        assertNull(SitePhone.normalize("0500000000"))
        assertNull(SitePhone.normalize("123"))
        assertNull(SitePhone.normalize("رقمي 966500000000"))
    }
}
