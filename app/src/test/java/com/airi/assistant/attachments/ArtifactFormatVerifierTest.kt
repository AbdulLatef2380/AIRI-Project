package com.airi.assistant.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ArtifactFormatVerifierTest {
    private val pptxMime = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    private val docxMime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    private val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private fun verify(name: String, content: String): ArtifactFormatVerifier.Result {
        val generated = DocumentGenerator.generate(name, content)
        return ArtifactFormatVerifier.verify(generated.fileName, generated.mimeType, generated.bytes)
    }

    private fun assertOk(name: String, content: String) {
        val result = verify(name, content)
        assertTrue("$name: ${result.problems}", result.ok)
    }

    @Test fun everyGeneratedFormatPassesItsOwnVerifier() {
        assertOk("deck.pptx", "العنوان\nالمحتوى\n---\nSecond\nline")
        assertOk("deck.odp", "Title\nbody\n---\nSecond")
        assertOk("report.docx", "# AIRI\nArabic مرحبا\n## Two")
        assertOk("table.xlsx", "Name,Value\nAIRI,42\nformula,=A2+B2")
        assertOk("table.ods", "Name,Value\nAIRI,42")
        assertOk("note.odt", "# Title\nbody")
        assertOk("book.epub", "كتاب\nفقرة ثانية")
        assertOk("data.json", "{\"ok\":true}")
        assertOk("data.csv", "a,b\n1,2")
        assertOk("page.html", "<p>AIRI</p>")
        assertOk("notes.md", "# AIRI")
    }

    @Test fun pdfFromThePortableBackendPassesTheVerifier() {
        PdfWriter.backendOverride = PortablePdfBackend
        try { assertOk("report.pdf", "AIRI report\nSecond line") } finally { PdfWriter.backendOverride = null }
    }

    @Test fun pptxNamedZipWithoutPresentationPartsIsRejected() {
        val fake = zip("hello.txt" to "not a presentation")
        val result = ArtifactFormatVerifier.verify("deck.pptx", pptxMime, fake)
        assertFalse(result.ok)
    }

    @Test fun pptxMissingThemeIsRejected() {
        val good = DocumentGenerator.generate("deck.pptx", "Title\nbody").bytes
        val result = ArtifactFormatVerifier.verify("deck.pptx", pptxMime, rebuild(good, drop = setOf("ppt/theme/theme1.xml")))
        assertFalse(result.ok)
        assertTrue(result.problems.any { it.contains("theme") })
    }

    @Test fun docxMissingMainPartIsRejected() {
        val good = DocumentGenerator.generate("a.docx", "text").bytes
        val result = ArtifactFormatVerifier.verify("a.docx", docxMime, rebuild(good, drop = setOf("word/document.xml")))
        assertFalse(result.ok)
    }

    @Test fun xlsxWithBrokenSheetXmlIsRejected() {
        val good = DocumentGenerator.generate("a.xlsx", "a,b\n1,2").bytes
        val broken = rebuild(good, replace = mapOf("xl/worksheets/sheet1.xml" to "<worksheet><sheetData>"))
        assertFalse(ArtifactFormatVerifier.verify("a.xlsx", xlsxMime, broken).ok)
    }

    @Test fun mimeTypeThatDoesNotMatchTheExtensionIsRejected() {
        val bytes = DocumentGenerator.generate("deck.pptx", "Title").bytes
        assertFalse(ArtifactFormatVerifier.verify("deck.pptx", docxMime, bytes).ok)
        assertFalse(ArtifactFormatVerifier.verify("deck.pptx", "", bytes).ok)
    }

    @Test fun truncatedZipIsRejected() {
        val bytes = DocumentGenerator.generate("a.docx", "text").bytes
        assertFalse(ArtifactFormatVerifier.verify("a.docx", docxMime, bytes.copyOf(bytes.size / 2)).ok)
    }

    @Test fun odfMimetypeMustBeFirstAndStored() {
        val good = DocumentGenerator.generate("a.odt", "text").bytes
        val reordered = rebuild(good, moveMimetypeLast = true)
        val result = ArtifactFormatVerifier.verify("a.odt", "application/vnd.oasis.opendocument.text", reordered)
        assertFalse(result.ok)
    }

    @Test fun epubWithoutNavigationDocumentIsRejected() {
        val good = DocumentGenerator.generate("a.epub", "text").bytes
        val opf = zipEntry(good, "OEBPS/content.opf").replace(" properties=\"nav\"", "")
        val result = ArtifactFormatVerifier.verify("a.epub", "application/epub+zip", rebuild(good, replace = mapOf("OEBPS/content.opf" to opf)))
        assertFalse(result.ok)
    }

    @Test fun pdfWithoutTrailerOrWithBadOffsetsIsRejected() {
        PdfWriter.backendOverride = PortablePdfBackend
        try {
            val bytes = DocumentGenerator.generate("a.pdf", "hello").bytes
            assertFalse(ArtifactFormatVerifier.verify("a.pdf", "application/pdf", bytes.copyOf(bytes.size - 40)).ok)
            val text = String(bytes, Charsets.ISO_8859_1).replaceFirst("1 0 obj", "9 0 obj")
            assertFalse(ArtifactFormatVerifier.verify("a.pdf", "application/pdf", text.toByteArray(Charsets.ISO_8859_1)).ok)
            assertFalse(ArtifactFormatVerifier.verify("a.pdf", "application/pdf", "not a pdf".toByteArray()).ok)
        } finally { PdfWriter.backendOverride = null }
    }

    @Test fun invalidTextContentIsRejected() {
        assertFalse(ArtifactFormatVerifier.verify("a.json", "application/json", "{'a':1}".toByteArray()).ok)
        assertFalse(ArtifactFormatVerifier.verify("a.json", "application/json", "{\"a\":1} trailing".toByteArray()).ok)
        assertFalse(ArtifactFormatVerifier.verify("a.csv", "text/csv", "a,b\n1".toByteArray()).ok)
        assertFalse(ArtifactFormatVerifier.verify("a.csv", "text/csv", "a,\"b\n1,2".toByteArray()).ok)
        assertFalse(ArtifactFormatVerifier.verify("a.txt", "text/plain", byteArrayOf(0x66, 0x6f, 0xC3.toByte())).ok)
        assertFalse(ArtifactFormatVerifier.verify("a.xml", "application/xml", "<a><b></a>".toByteArray()).ok)
    }

    @Test fun csvWithQuotedMultilineCellIsOneRecord() {
        assertTrue(ArtifactFormatVerifier.verify("a.csv", "text/csv", "name,note\nAIRI,\"line one\nline two\"".toByteArray()).ok)
    }

    @Test fun zipArchivesAreOpenedNotJustChecked() {
        assertTrue(ArtifactFormatVerifier.verify("bundle.zip", "application/zip", zip("a.txt" to "x")).ok)
        assertFalse(ArtifactFormatVerifier.verify("bundle.zip", "application/zip", "PK\u0003\u0004garbage".toByteArray()).ok)
    }

    @Test fun unknownExtensionsCannotBeReportedAsVerified() {
        assertFalse(ArtifactFormatVerifier.verify("tool.exe", "application/octet-stream", byteArrayOf(1, 2, 3)).ok)
        assertEquals("exe", ArtifactFormatVerifier.verify("tool.exe", "application/octet-stream", byteArrayOf(1)).format)
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private fun zip(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().use { out ->
        ZipOutputStream(out).use { z -> files.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } }
        out.toByteArray()
    }

    private fun zipEntry(bytes: ByteArray, name: String): String = ZipInputStream(bytes.inputStream()).use { z ->
        while (true) { val e = z.nextEntry ?: break; if (e.name == name) return@use z.readBytes().toString(Charsets.UTF_8) }
        error("missing $name")
    }

    private fun rebuild(
        bytes: ByteArray,
        drop: Set<String> = emptySet(),
        replace: Map<String, String> = emptyMap(),
        moveMimetypeLast: Boolean = false,
    ): ByteArray {
        val entries = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) { val e = z.nextEntry ?: break; entries += e.name to z.readBytes() }
        }
        val ordered = if (moveMimetypeLast) entries.sortedBy { if (it.first == "mimetype") 1 else 0 } else entries
        return ByteArrayOutputStream().use { out ->
            ZipOutputStream(out).use { z ->
                ordered.filter { it.first !in drop }.forEach { (n, c) ->
                    z.putNextEntry(ZipEntry(n)); z.write(replace[n]?.toByteArray() ?: c); z.closeEntry()
                }
            }
            out.toByteArray()
        }
    }
}
