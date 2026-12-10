package com.airi.assistant.attachments

import com.airi.assistant.agent.loop.tool.BuiltinTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.ZipInputStream

class UnifiedArtifactContractTest {
    @Test
    fun allUnifiedArtifactToolsAreRegistered() {
        val names = BuiltinTools.ALL.map { it.name }.toSet()
        assertTrue(names.containsAll(setOf(
            "generate_document", "generate_spreadsheet", "generate_pdf",
            "generate_text_artifact",
            "generate_presentation", "generate_website", "generate_app",
            "process_image", "process_audio", "process_video", "compress_files",
        )))
        assertTrue("generate_audio" !in names)
        assertTrue("generate_video" !in names)
        assertTrue("generate_image" !in names)
    }

    @Test
    fun pdfGeneratorProducesPhysicalPdfSignatureAndCrossReference() {
        val generated = DocumentGenerator.generate("report.pdf", "AIRI report\nSecond line")
        assertEquals("application/pdf", generated.mimeType)
        val text = generated.bytes.toString(Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue(text.contains("xref"))
        assertTrue(text.endsWith("%%EOF\n"))
        assertTrue(generated.bytes.isNotEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun unsupportedDocumentFormatCannotReportSuccess() {
        DocumentGenerator.generate("missing-format.bin", "content")
    }

    @Test
    fun textFormatsHaveCanonicalMimeAndUtf8Bytes() {
        val json = DocumentGenerator.generate("data.json", "{\"ok\":true}")
        val html = DocumentGenerator.generate("page.html", "<p>AIRI</p>")
        assertEquals("application/json", json.mimeType)
        assertEquals("text/html", html.mimeType)
        assertTrue(json.bytes.toString(Charsets.UTF_8).contains("ok"))
        assertTrue(html.bytes.toString(Charsets.UTF_8).contains("AIRI"))
    }

    @Test
    fun generatedOfficeAndOdfFormatsAreOpenablePackagesAndPdfIsGeneratable() {
        assertTrue(DocumentFormatRegistry.generatable("pdf"))
        val generated = listOf(
            DocumentGenerator.generate("report.docx", "AIRI document"),
            DocumentGenerator.generate("table.xlsx", "name,value\nAIRI,1"),
            DocumentGenerator.generate("slides.odp", "Title\n---\nSecond slide"),
            DocumentGenerator.generate("deck.pptx", "Title\n---\nSecond slide"),
        )
        generated.forEach { document ->
            assertTrue("${document.fileName} must not be empty", document.bytes.isNotEmpty())
            val entries = ZipInputStream(document.bytes.inputStream()).use { zip ->
                val names = mutableSetOf<String>()
                while (true) {
                    val entry = zip.nextEntry ?: break
                    names += entry.name
                }
                names
            }
            assertTrue("${document.fileName} must be a non-empty package", entries.isNotEmpty())
            when (document.fileName.substringAfterLast('.')) {
                "docx" -> assertTrue("DOCX main part missing", "word/document.xml" in entries)
                "xlsx" -> assertTrue("XLSX workbook part missing", "xl/workbook.xml" in entries)
                "odp" -> assertTrue("ODP content part missing", "content.xml" in entries)
                "pptx" -> assertTrue("PPTX presentation part missing", "ppt/presentation.xml" in entries)
            }
            assertTrue(
                "${document.fileName} must include package metadata",
                "[Content_Types].xml" in entries || "mimetype" in entries,
            )
        }
    }
}
