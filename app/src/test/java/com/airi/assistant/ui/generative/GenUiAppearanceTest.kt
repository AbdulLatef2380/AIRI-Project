package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenUiAppearanceTest {
    private fun compile(blocks: String) =
        GenerativeUiCompiler.compileDetailed("```airi-ui\n{\"version\":1,\"blocks\":[$blocks]}\n```")

    private fun block(json: String) = (compile(json) as GenerativeUiCompileResult.Accepted).value.document.blocks.single()

    private fun rejected(json: String) = assertTrue(json, compile(json) is GenerativeUiCompileResult.Rejected)

    @Test fun statToneIsAHintNeverAFailure() {
        val up = block("""{"type":"stat","id":"s","value":"5","delta":"+2%","tone":"Positive"}""") as GenerativeUiBlock.Stat
        assertEquals(Tone.POSITIVE, up.tone)
        val odd = block("""{"type":"stat","id":"s","value":"5","tone":"purple"}""") as GenerativeUiBlock.Stat
        assertEquals(Tone.NEUTRAL, odd.tone)
    }

    @Test fun linksMustBePublicHttps() {
        listOf("http://example.com", "https://localhost/x", "https://10.0.0.1/", "https://u:p@example.com/", "intent://x").forEach {
            rejected("""{"type":"link_card","id":"l","label":"x","url":"$it"}""")
        }
    }

    @Test fun imageTakesAQueryOrASourceNotBoth() {
        val asked = block("""{"type":"image","id":"i","alt":"a","query":"Nile at Khartoum"}""") as GenerativeUiBlock.Image
        assertEquals("Nile at Khartoum", asked.query)
        assertEquals("", asked.source)
        rejected("""{"type":"image","id":"i","alt":"a","query":"x","source":"https://example.com/a.png"}""")
        rejected("""{"type":"image","id":"i","alt":"a"}""")
    }

    @Test fun columnsNeedTwoToFour() {
        rejected("""{"type":"columns","id":"c","items":[{"id":"a","title":"A"}]}""")
    }

    @Test fun consecutiveStatsShareRowsOfTwo() {
        val ui = (compile((1..3).joinToString(",") { """{"type":"stat","id":"s$it","value":"$it"}""" }) as GenerativeUiCompileResult.Accepted).value
        assertEquals(listOf(2, 1), GenerativeUiRows.group(ui.document.blocks).map { it.size })
    }

    @Test fun imageSearchPicksTheBestAllowedResult() {
        val body = """{"query":{"pages":{
            "2":{"index":2,"imageinfo":[{"thumburl":"https://upload.wikimedia.org/b.jpg","descriptionurl":"https://commons.wikimedia.org/wiki/File:B","extmetadata":{"Artist":{"value":"<a href='x'>Sam</a>"},"LicenseShortName":{"value":"CC BY 4.0"}}}]},
            "1":{"index":1,"imageinfo":[{"thumburl":"http://upload.wikimedia.org/a.jpg","descriptionurl":"https://commons.wikimedia.org/wiki/File:A"}]}}}}"""
        val found = GenerativeUiImageSearch.parse(body)!!
        assertEquals("https://upload.wikimedia.org/b.jpg", found.url)
        assertEquals("Sam · CC BY 4.0", found.credit)
        assertNull(GenerativeUiImageSearch.parse("{}"))
        assertTrue(GenerativeUiImageSearch.requestUrl("a & b").endsWith("gsrsearch=filetype%3Abitmap+a+%26+b"))
    }
}
