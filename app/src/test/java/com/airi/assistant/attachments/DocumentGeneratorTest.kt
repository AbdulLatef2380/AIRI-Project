package com.airi.assistant.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipInputStream

class DocumentGeneratorTest {
    @Test fun generatesBoundedTextFormats() {
        val generated = DocumentGenerator.generate("report.md", "# AIRI")
        assertEquals("text/markdown", generated.mimeType)
        assertEquals("# AIRI", generated.bytes.toString(Charsets.UTF_8))
    }

    @Test fun generatesAllSupportedTextMimeTypesAsUtf8() {
        val cases = mapOf(
            "data.csv" to "text/csv",
            "data.tsv" to "text/tab-separated-values",
            "data.json" to "application/json",
            "page.html" to "text/html",
            "notes.txt" to "text/plain",
            "config.yaml" to "application/yaml",
        )
        cases.forEach { (name, mime) ->
            val generated = DocumentGenerator.generate(name, "AIRI مرحبا")
            assertEquals(mime, generated.mimeType)
            assertEquals("AIRI مرحبا", generated.bytes.toString(Charsets.UTF_8))
        }
    }

    @Test fun generatedOdtAndEpubAreReadableBySharedExtractor() {
        val odt = DocumentGenerator.generate("report.odt", "ODF content")
        val odtFile = File.createTempFile("airi-generated-", ".odt")
        val epub = DocumentGenerator.generate("book.epub", "EPUB content")
        val epubFile = File.createTempFile("airi-generated-", ".epub")
        try {
            odtFile.writeBytes(odt.bytes)
            epubFile.writeBytes(epub.bytes)
            assertTrue(AttachmentContentExtractor.extract(odtFile, odt.mimeType, odt.fileName).contains("ODF content"))
            assertTrue(AttachmentContentExtractor.extract(epubFile, epub.mimeType, epub.fileName).contains("EPUB content"))
        } finally { odtFile.delete(); epubFile.delete() }
    }

    @Test fun generatesValidDocxPackageAndReadableText() {
        val generated = DocumentGenerator.generate("report.docx", "# AIRI\nArabic مرحبا")
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", generated.mimeType)
        val entries = zipEntries(generated.bytes)
        assertTrue("[Content_Types].xml" in entries)
        assertTrue("word/document.xml" in entries)
        val file = File.createTempFile("airi-generated-", ".docx")
        try {
            file.writeBytes(generated.bytes)
            assertTrue(AttachmentContentExtractor.extract(file, generated.mimeType, generated.fileName).contains("AIRI"))
        } finally { file.delete() }
    }

    @Test fun generatesXlsxFromCsvAndPreservesCells() {
        val generated = DocumentGenerator.generate("data.xlsx", "Name,Value\nAIRI,42")
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", generated.mimeType)
        val entries = zipEntries(generated.bytes)
        assertTrue("xl/workbook.xml" in entries)
        assertTrue("xl/worksheets/sheet1.xml" in entries)
        val file = File.createTempFile("airi-generated-", ".xlsx")
        try {
            file.writeBytes(generated.bytes)
            val extracted = AttachmentContentExtractor.extract(file, generated.mimeType, generated.fileName)
            assertTrue(extracted.contains("Name"))
            assertTrue(extracted.contains("42"))
        } finally { file.delete() }
    }

    @Test fun generatesOneOdpPagePerSlideSeparator() {
        val generated = DocumentGenerator.generate("deck.odp", "العنوان\nالمحتوى\n---\nالشريحة الثانية")
        val content = zipEntry(generated.bytes, "content.xml")
        assertEquals(2, Regex("<draw:page\\b").findAll(content).count())
        assertTrue(content.contains("Slide 1"))
        assertTrue(content.contains("Slide 2"))
    }

    @Test fun generatesValidPptxPackageWithOneSlidePerSeparator() {
        val generated = DocumentGenerator.generate("deck.pptx", "العنوان\nالمحتوى\n---\nالشريحة الثانية")
        assertEquals("application/vnd.openxmlformats-officedocument.presentationml.presentation", generated.mimeType)
        val entries = zipEntries(generated.bytes)
        assertTrue("[Content_Types].xml" in entries)
        assertTrue("ppt/presentation.xml" in entries)
        assertTrue("ppt/slides/slide1.xml" in entries)
        assertTrue("ppt/slides/slide2.xml" in entries)
        assertEquals(2, entries.count { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) })
        val contentTypes = zipEntry(generated.bytes, "[Content_Types].xml")
        assertTrue(contentTypes.contains("presentationml.presentation.main+xml"))
        assertTrue(zipEntry(generated.bytes, "ppt/slides/slide1.xml").contains("العنوان"))
        assertTrue(zipEntry(generated.bytes, "ppt/slides/slide2.xml").contains("الشريحة الثانية"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyPptxContent() {
        DocumentGenerator.generate("empty.pptx", "   ")
    }

    @Test fun pdfRejectsScriptsItCannotDrawInsteadOfWritingBoxes() {
        PdfWriter.backendOverride = PortablePdfBackend
        try {
            val error = runCatching { DocumentGenerator.generate("arabic.pdf", "تقرير AIRI مرحبا") }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertTrue(error!!.message!!.contains("U+"))
        } finally { PdfWriter.backendOverride = null }
    }

    @Test fun xlsxPreservesNumericCellsAndFormulaCells() {
        val generated = DocumentGenerator.generate("data.xlsx", "Amount,Tax,Total\n10,2,=A2+B2")
        val sheet = zipEntry(generated.bytes, "xl/worksheets/sheet1.xml")
        assertTrue(sheet.contains("<v>10</v>"))
        assertTrue(sheet.contains("<f>A2+B2</f>"))
    }

    private fun zipEntries(bytes: ByteArray): Set<String> = ZipInputStream(bytes.inputStream()).use { zip ->
        buildSet { while (true) { val entry = zip.nextEntry ?: break; add(entry.name) } }
    }

    private fun zipEntry(bytes: ByteArray, name: String): String = ZipInputStream(bytes.inputStream()).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.name == name) return@use zip.readBytes().toString(Charsets.UTF_8)
        }
        error("Missing ZIP entry: $name")
    }
}
