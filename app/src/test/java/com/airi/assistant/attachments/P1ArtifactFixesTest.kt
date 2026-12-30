package com.airi.assistant.attachments

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale
import java.util.zip.ZipInputStream

/** Regression tests for the P1 audit findings (PPTX route, format gate, PDF, XLSX safety). */
class P1ArtifactFixesTest {
    private var originalLocale: Locale = Locale.getDefault()

    @Before fun forcePortablePdfBackend() {
        originalLocale = Locale.getDefault()
        PdfWriter.backendOverride = PortablePdfBackend
    }

    @After fun restore() {
        PdfWriter.backendOverride = null
        Locale.setDefault(originalLocale)
    }

    // ── PPTX / presentation naming (F1, F2, D-1..D-3) ─────────────────────────

    @Test fun presentationNameNeverBecomesPptxDotOdp() {
        assertEquals("deck.pptx", GeneratedArtifactService.presentationFileName("deck.pptx"))
        assertEquals("deck.odp", GeneratedArtifactService.presentationFileName("deck.odp"))
        assertEquals("deck.pptx", GeneratedArtifactService.presentationFileName("deck"))
        assertEquals("deck.pptx", GeneratedArtifactService.presentationFileName("deck.pdf"))
        assertEquals("deck.pptx", GeneratedArtifactService.presentationFileName("deck.ppt"))
        assertEquals(GeneratedArtifactService.DEFAULT_PRESENTATION_FILE, GeneratedArtifactService.presentationFileName("  "))
        assertEquals("airi-presentation.pptx", GeneratedArtifactService.DEFAULT_PRESENTATION_FILE)
    }

    @Test fun pptxPackageIsCompleteAndVerifies() {
        val generated = DocumentGenerator.generate("deck.pptx", "العنوان\n- نقطة\n---\nSecond")
        val entries = entryNames(generated.bytes)
        listOf(
            "ppt/presentation.xml", "ppt/slideMasters/slideMaster1.xml", "ppt/slideLayouts/slideLayout1.xml",
            "ppt/theme/theme1.xml", "ppt/presProps.xml", "ppt/viewProps.xml", "ppt/tableStyles.xml",
            "ppt/slideMasters/_rels/slideMaster1.xml.rels", "docProps/core.xml", "docProps/app.xml",
        ).forEach { assertTrue("$it missing", it in entries) }
        assertTrue(entryText(generated.bytes, "ppt/slideMasters/_rels/slideMaster1.xml.rels").contains("/theme"))
        assertTrue(ArtifactFormatVerifier.verify(generated.fileName, generated.mimeType, generated.bytes).ok)
    }

    @Test fun rightToLeftSlidesGetExplicitDirection() {
        val bytes = DocumentGenerator.generate("deck.pptx", "عنوان\nنص").bytes
        val slide = entryText(bytes, "ppt/slides/slide1.xml")
        assertTrue(slide.contains("rtl=\"1\""))
        assertTrue(slide.contains("lang=\"ar-SA\""))
        val latin = entryText(DocumentGenerator.generate("deck.pptx", "Title\nText").bytes, "ppt/slides/slide1.xml")
        assertFalse(latin.contains("rtl=\"1\""))
    }

    @Test fun longSlideContinuesInsteadOfBeingTruncated() {
        val body = (1..30).joinToString("\n") { "point $it" }
        val bytes = DocumentGenerator.generate("deck.pptx", "Title\n$body").bytes
        val slides = entryNames(bytes).filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
        assertEquals(3, slides.size)
        assertTrue(entryText(bytes, "ppt/slides/slide3.xml").contains("point 30"))
        assertTrue(entryText(bytes, "ppt/slides/slide1.xml").contains("Title (1/3)"))
    }

    @Test fun moreThanOneHundredSlidesIsRejectedNotCut() {
        val content = (1..101).joinToString("\n---\n") { "Slide $it" }
        val error = runCatching { DocumentGenerator.generate("deck.pptx", content) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test fun controlCharactersCannotCorruptTheXml() {
        val bytes = DocumentGenerator.generate("deck.pptx", "Ti\u0001tle\u0000\nbo\u000Bdy").bytes
        assertTrue(ArtifactFormatVerifier.verify("deck.pptx", PptxGenerator.MIME, bytes).ok)
        assertTrue(entryText(bytes, "ppt/slides/slide1.xml").contains("Title"))
    }

    // ── PDF (F11) ─────────────────────────────────────────────────────────────

    @Test fun longPdfFlowsOntoManyPagesAndKeepsEveryLine() {
        val text = (1..400).joinToString("\n") { "Line number $it" }
        val bytes = DocumentGenerator.generate("long.pdf", text).bytes
        val pdf = String(bytes, Charsets.ISO_8859_1)
        val pages = Regex("/Type /Page /Parent").findAll(pdf).count()
        assertTrue("expected several pages but was $pages", pages >= 8)
        assertTrue(pdf.contains(hex("Line number 400")))
        assertTrue(pdf.contains(hex("Line number 1")))
        assertTrue(ArtifactFormatVerifier.verify("long.pdf", "application/pdf", bytes).ok)
    }

    @Test fun longLinesAreWrappedInsideThePage() {
        val bytes = DocumentGenerator.generate("wrap.pdf", "word ".repeat(300)).bytes
        val pdf = String(bytes, Charsets.ISO_8859_1)
        assertTrue(Regex("Tj ET").findAll(pdf).count() > 5)
    }

    @Test fun pdfOverThePageLimitIsRejectedNotTruncated() {
        val text = (1..60_000).joinToString("\n") { "x" }
        val error = runCatching { DocumentGenerator.generate("huge.pdf", text) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(error!!.message!!.contains("page limit"))
    }

    @Test fun portablePdfRefusesArabicWithAClearError() {
        val error = runCatching { DocumentGenerator.generate("ar.pdf", "تقرير") }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertTrue(error!!.message!!.contains("Android PDF backend"))
    }

    @Test fun pdfLatinAccentsAndPunctuationAreEncoded() {
        val bytes = DocumentGenerator.generate("a.pdf", "Café – “quoted” (parens) \\ €5").bytes
        val pdf = String(bytes, Charsets.ISO_8859_1)
        assertTrue(pdf.contains("43 61 66".replace(" ", "")))   // "Caf"
        assertTrue(ArtifactFormatVerifier.verify("a.pdf", "application/pdf", bytes).ok)
    }

    @Test fun arabicDefaultLocaleDoesNotChangeXrefDigits() {
        Locale.setDefault(Locale("ar", "SA"))
        val bytes = DocumentGenerator.generate("a.pdf", "hello").bytes
        val pdf = String(bytes, Charsets.ISO_8859_1)
        assertTrue(Regex("\\d{10} 00000 n \\n").containsMatchIn(pdf))
        assertTrue(ArtifactFormatVerifier.verify("a.pdf", "application/pdf", bytes).ok)
    }

    // ── XLSX safety (F13) ─────────────────────────────────────────────────────

    @Test fun nonFiniteAndSuffixedNumbersStayText() {
        val sheet = sheet("a,b,c,d,e\nNaN,Infinity,1f,2d,007")
        assertFalse(sheet.contains("<v>NaN</v>"))
        assertFalse(sheet.contains("<v>Infinity</v>"))
        assertFalse(sheet.contains("<v>1f</v>"))
        assertFalse(sheet.contains("<v>007</v>"))
        assertTrue(sheet.contains("<t xml:space=\"preserve\">NaN</t>"))
    }

    @Test fun dangerousFormulasBecomeInertText() {
        val sheet = sheet("x\n=HYPERLINK(\"http://evil\",\"x\")\n=cmd|' /C calc'!A0\n=SUM(A1:A3)")
        assertFalse(sheet.contains("<f>HYPERLINK"))
        assertFalse(sheet.contains("<f>cmd"))
        assertTrue(sheet.contains("<f>SUM(A1:A3)</f>"))
    }

    @Test fun quotedMultilineCsvCellStaysOneCell() {
        val sheet = sheet("name,note\nAIRI,\"line one\nline two\"")
        assertEquals(2, Regex("<row ").findAll(sheet).count())
        assertTrue(sheet.contains("line one\nline two"))
    }

    // ── EPUB / ODF / DOCX quality (F14, F15, F12) ────────────────────────────

    @Test fun epubHasNavigationModifiedDateAndLanguage() {
        val bytes = DocumentGenerator.generate("book.epub", "text").bytes
        val opf = entryText(bytes, "OEBPS/content.opf")
        assertTrue(opf.contains("properties=\"nav\""))
        assertTrue(opf.contains("dcterms:modified"))
        assertTrue(opf.contains("<dc:language>und</dc:language>"))
        assertTrue(entryText(DocumentGenerator.generate("book.epub", "كتاب").bytes, "OEBPS/content.opf").contains("<dc:language>ar</dc:language>"))
    }

    @Test fun odsWritesRealCellsNotOneBigCell() {
        val content = entryText(DocumentGenerator.generate("t.ods", "Name,Value\nAIRI,42").bytes, "content.xml")
        assertEquals(2, Regex("<table:table-row>").findAll(content).count())
        assertTrue(content.contains("office:value-type=\"float\" office:value=\"42\""))
        assertTrue(content.contains("office:version=\"1.3\""))
    }

    @Test fun odpHasMasterPageAndFrames() {
        val bytes = DocumentGenerator.generate("d.odp", "Title\nbody\n---\nTwo").bytes
        assertTrue("styles.xml" in entryNames(bytes))
        assertTrue(entryText(bytes, "styles.xml").contains("style:master-page"))
        assertTrue(entryText(bytes, "content.xml").contains("draw:master-page-name=\"Default\""))
    }

    @Test fun docxDefinesHeadingStylesAndRightToLeftParagraphs() {
        val bytes = DocumentGenerator.generate("a.docx", "# عنوان\nنص عربي\n#hashtag").bytes
        val styles = entryText(bytes, "word/styles.xml")
        (1..6).forEach { assertTrue(styles.contains("w:styleId=\"Heading$it\"")) }
        val document = entryText(bytes, "word/document.xml")
        assertTrue(document.contains("<w:bidi/>"))
        assertTrue(document.contains("<w:rtl/>"))
        assertEquals(1, Regex("w:pStyle").findAll(document).count())  // "#hashtag" is not a heading
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private fun sheet(csv: String) = entryText(DocumentGenerator.generate("t.xlsx", csv).bytes, "xl/worksheets/sheet1.xml")

    private fun hex(text: String) = text.toByteArray(Charsets.ISO_8859_1).joinToString("") { "%02X".format(Locale.ROOT, it.toInt() and 0xFF) }

    private fun entryNames(bytes: ByteArray): Set<String> = ZipInputStream(bytes.inputStream()).use { z ->
        buildSet { while (true) { val e = z.nextEntry ?: break; add(e.name) } }
    }

    private fun entryText(bytes: ByteArray, name: String): String = ZipInputStream(bytes.inputStream()).use { z ->
        while (true) { val e = z.nextEntry ?: break; if (e.name == name) return@use z.readBytes().toString(Charsets.UTF_8) }
        error("missing $name")
    }

    @Test
    fun airiThemeLineColoursTheDeckAndNeverShowsAsText() {
        val content = "@airi-theme: night\nCover\n---\nNext"
        org.junit.Assert.assertEquals(PptxGenerator.Pack.NIGHT, PptxGenerator.packOf(content))
        org.junit.Assert.assertEquals("Cover", PptxGenerator.splitSlides(content).first().title)
        val bytes = PptxGenerator.generate("deck.pptx", content).bytes
        assertTrue(ArtifactFormatVerifier.verify("deck.pptx", PptxGenerator.MIME, bytes).ok)
    }

    @Test
    fun previewReadsBackTheSlidesAndColours() {
        val bytes = PptxGenerator.generate("deck.pptx", "@airi-theme: night\nA & B\n- one\n---\nNext").bytes
        val deck = com.airi.assistant.ui.screens.readDeck(bytes.inputStream())!!
        org.junit.Assert.assertEquals(listOf(listOf("A & B", "one"), listOf("Next")), deck.slides)
        org.junit.Assert.assertEquals(0xFF121416L, deck.background)
    }
}
