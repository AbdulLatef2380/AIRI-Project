package com.airi.assistant.attachments

import com.airi.assistant.attachments.SlideDesign.Layout
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlideDesignTest {
    @Test
    fun layoutFollowsTheContent() {
        assertEquals(Layout.COVER, SlideDesign.layoutOf(0, listOf("2026")))
        assertEquals(Layout.STATS, SlideDesign.layoutOf(1, listOf("الإيرادات: 38.6", "92% | رضا العملاء")))
        assertEquals(Layout.CARDS, SlideDesign.layoutOf(1, listOf("one", "two", "three")))
        assertEquals(Layout.LIST, SlideDesign.layoutOf(1, listOf("one", "two")))
        assertNull(SlideDesign.stat("Note: call us"))
    }

    @Test
    fun everyPieceStaysOnTheSlide() {
        val samples = listOf(listOf("a"), listOf("x: 1", "y: 2"), listOf("a", "b", "c"), listOf("a", "b", "c", "d"))
        samples.forEachIndexed { i, lines ->
            val page = SlideDesign.page(i, "Title", lines)
            (page.words + page.title).forEach {
                assertTrue(it.x >= 0 && it.y >= 0 && it.x + it.w <= SlideDesign.WIDTH && it.y + it.h <= SlideDesign.HEIGHT)
            }
        }
    }

    @Test
    fun themedDecksAreDesignedAndKeepEveryLine() {
        val content = "@airi-theme: palm\nالحصاد\n2026\n---\nأرقام\nالإنتاج: 1240\nالأسواق: 9\n---\nما نجح\nالتصدير\nالمتجر\nالري"
        val deck = PptxGenerator.generate("deck.pptx", content)
        assertTrue(ArtifactFormatVerifier.verify(deck.fileName, deck.mimeType, deck.bytes).ok)
        val xml = ZipInputStream(deck.bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.filter { it.name.startsWith("ppt/slides/slide") }
                .joinToString("") { zip.readBytes().decodeToString() }
        }
        listOf("2026", "1240", "الأسواق", "التصدير", "الري").forEach { assertTrue(it, xml.contains(it)) }
    }
}
