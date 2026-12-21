package com.airi.assistant.attachments

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Deterministic local writers for text, OOXML, ODF, and EPUB artifacts. */
object DocumentGenerator {
    data class GeneratedDocument(val fileName: String, val mimeType: String, val bytes: ByteArray)

    private const val XML_DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
    private const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val MAX_XLSX_ROWS = 1_048_576
    private const val MAX_XLSX_COLUMNS = 16_384
    private const val MAX_XLSX_CELL_CHARS = 32_767

    fun generate(fileName: String, content: String): GeneratedDocument {
        val safeName = fileName.trim().substringAfterLast('/').substringAfterLast('\\')
        require(safeName.isNotBlank()) { "A file name is required" }
        val extension = safeName.substringAfterLast('.', "").lowercase()
        if (extension in PACKAGED_EXTENSIONS) require(content.isNotBlank()) { "Document content must not be blank" }
        return when (extension) {
            "txt", "md", "csv", "tsv", "json", "xml", "html", "htm", "yaml", "yml", "log" ->
                GeneratedDocument(safeName, mimeFor(extension), content.toByteArray(StandardCharsets.UTF_8))
            "docx" -> generateDocx(safeName, content)
            "xlsx" -> generateXlsx(safeName, content)
            "pptx" -> PptxGenerator.generate(safeName, content).let { GeneratedDocument(it.fileName, it.mimeType, it.bytes) }
            "odt" -> generateOdf(safeName, "application/vnd.oasis.opendocument.text", "text", content)
            "ods" -> generateOdf(safeName, "application/vnd.oasis.opendocument.spreadsheet", "spreadsheet", content)
            "odp" -> generateOdf(safeName, "application/vnd.oasis.opendocument.presentation", "presentation", content)
            "epub" -> generateEpub(safeName, content)
            "pdf" -> GeneratedDocument(safeName, "application/pdf", PdfWriter.render(content))
            else -> throw IllegalArgumentException("No local generator exists for .$safeName")
        }
    }

    private val PACKAGED_EXTENSIONS = setOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "pdf")

    // ── DOCX ──────────────────────────────────────────────────────────────────

    private fun generateDocx(fileName: String, content: String): GeneratedDocument {
        val body = content.lineSequence().joinToString("") { line ->
            val trimmed = line.trimStart()
            val hashes = trimmed.takeWhile { it == '#' }.length
            val isHeading = hashes > 0 && (trimmed.length == hashes || trimmed[hashes] == ' ' || trimmed[hashes] == '\t')
            val value = if (isHeading) trimmed.drop(hashes).trim() else line
            val rtl = XmlText.isRtl(value)
            val style = if (isHeading) "<w:pStyle w:val=\"Heading${hashes.coerceIn(1, 6)}\"/>" else ""
            val properties = if (isHeading || rtl) "<w:pPr>$style${if (rtl) "<w:bidi/>" else ""}</w:pPr>" else ""
            val runProperties = if (rtl) "<w:rPr><w:rtl/></w:rPr>" else ""
            "<w:p>$properties<w:r>$runProperties<w:t xml:space=\"preserve\">${XmlText.escape(value)}</w:t></w:r></w:p>"
        }
        val document = "$XML_DECL<w:document xmlns:w=\"$W_NS\"><w:body>$body<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/>" +
            "<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>"
        val bytes = zipBytes { zip ->
            entry(zip, "[Content_Types].xml", "$XML_DECL<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/><Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/><Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/></Types>")
            entry(zip, "_rels/.rels", packageRelationships("word/document.xml"))
            entry(zip, "word/document.xml", document)
            entry(zip, "word/styles.xml", docxStyles())
            entry(zip, "word/_rels/document.xml.rels", "$XML_DECL<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"$REL_NS/styles\" Target=\"styles.xml\"/></Relationships>")
            entry(zip, "docProps/core.xml", coreProperties(fileName))
        }
        return GeneratedDocument(fileName, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", bytes)
    }

    private fun docxStyles(): String {
        val sizes = intArrayOf(40, 32, 28, 26, 24, 22)
        val headings = (1..6).joinToString("") { level ->
            val size = sizes[level - 1]
            "<w:style w:type=\"paragraph\" w:styleId=\"Heading$level\"><w:name w:val=\"heading $level\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>" +
                "<w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"80\"/><w:outlineLvl w:val=\"${level - 1}\"/></w:pPr>" +
                "<w:rPr><w:b/><w:bCs/><w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/></w:rPr></w:style>"
        }
        return "$XML_DECL<w:styles xmlns:w=\"$W_NS\"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Arial\" w:hAnsi=\"Arial\" w:cs=\"Arial\"/>" +
            "<w:sz w:val=\"22\"/><w:szCs w:val=\"22\"/><w:lang w:val=\"en-US\" w:bidi=\"ar-SA\"/></w:rPr></w:rPrDefault></w:docDefaults>" +
            "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>$headings</w:styles>"
    }

    // ── XLSX ──────────────────────────────────────────────────────────────────

    private val NUMBER = Regex("-?(?:0|[1-9]\\d*)(?:\\.\\d+)?(?:[eE][+-]?\\d+)?")
    private val FORMULA_CHARS = Regex("[A-Za-z0-9_\$.,:;+\\-*/^%&<>=()\" ]+")
    private val FUNCTION_CALL = Regex("([A-Za-z][A-Za-z0-9_.]*)\\(")
    private val SAFE_FUNCTIONS = setOf(
        "SUM", "AVERAGE", "MIN", "MAX", "COUNT", "COUNTA", "IF", "IFERROR", "ROUND", "ROUNDUP", "ROUNDDOWN",
        "ABS", "SQRT", "POWER", "MOD", "INT", "PRODUCT", "MEDIAN", "AND", "OR", "NOT", "SUMIF", "COUNTIF",
        "AVERAGEIF", "LEN", "UPPER", "LOWER", "TRIM", "LEFT", "RIGHT", "MID", "CONCAT", "CONCATENATE", "TODAY", "NOW",
    )

    /** Only finite plain decimals with at most 15 significant digits become numeric cells; "NaN", "1f", "007" stay text. */
    private fun isSafeNumber(value: String): Boolean {
        if (!NUMBER.matches(value)) return false
        val digits = value.substringBefore('e').substringBefore('E').count { it.isDigit() }
        if (digits > 15) return false
        return value.toDoubleOrNull()?.isFinite() == true
    }

    /**
     * A leading "=" becomes a live formula only when it uses arithmetic, cell references and an allow-listed
     * set of functions. Anything else (HYPERLINK, WEBSERVICE, DDE pipes, external references, ...) is stored as
     * inert text, so generated spreadsheets cannot carry formula injection.
     */
    private fun isSafeFormula(formula: String): Boolean {
        if (formula.isBlank() || formula.length > 8_192 || !FORMULA_CHARS.matches(formula)) return false
        return FUNCTION_CALL.findAll(formula).all { it.groupValues[1].uppercase() in SAFE_FUNCTIONS }
    }

    private fun generateXlsx(fileName: String, content: String): GeneratedDocument {
        val parsed = DelimitedText.parse(content, DelimitedText.detectDelimiter(content))
        parsed.error?.let { throw IllegalArgumentException(it) }
        val rows = parsed.rows.ifEmpty { listOf(listOf("")) }
        require(rows.size <= MAX_XLSX_ROWS) { "Spreadsheet has more than $MAX_XLSX_ROWS rows" }
        val rowXml = rows.mapIndexed { rowIndex, cells ->
            require(cells.size <= MAX_XLSX_COLUMNS) { "Spreadsheet row ${rowIndex + 1} has more than $MAX_XLSX_COLUMNS columns" }
            val cellsXml = cells.mapIndexedNotNull { column, value ->
                require(value.length <= MAX_XLSX_CELL_CHARS) { "Spreadsheet cell ${columnName(column)}${rowIndex + 1} exceeds $MAX_XLSX_CELL_CHARS characters" }
                val reference = "${columnName(column)}${rowIndex + 1}"
                when {
                    value.isEmpty() -> null
                    value.startsWith("=") && isSafeFormula(value.drop(1)) -> "<c r=\"$reference\"><f>${XmlText.escape(value.drop(1))}</f></c>"
                    isSafeNumber(value) -> "<c r=\"$reference\"><v>$value</v></c>"
                    else -> "<c r=\"$reference\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${XmlText.escape(value)}</t></is></c>"
                }
            }.joinToString("")
            "<row r=\"${rowIndex + 1}\">$cellsXml</row>"
        }.joinToString("")
        val sheet = "$XML_DECL<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>$rowXml</sheetData></worksheet>"
        val workbook = "$XML_DECL<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"$REL_NS\"><sheets><sheet name=\"AIRI\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>"
        val bytes = zipBytes { zip ->
            entry(zip, "[Content_Types].xml", "$XML_DECL<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/><Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/></Types>")
            entry(zip, "_rels/.rels", packageRelationships("xl/workbook.xml"))
            entry(zip, "xl/workbook.xml", workbook)
            entry(zip, "xl/_rels/workbook.xml.rels", relationship("$REL_NS/worksheet", "worksheets/sheet1.xml"))
            entry(zip, "xl/worksheets/sheet1.xml", sheet)
            entry(zip, "docProps/core.xml", coreProperties(fileName))
        }
        return GeneratedDocument(fileName, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", bytes)
    }

    private fun columnName(index: Int): String {
        var value = index + 1
        val result = StringBuilder()
        while (value > 0) { result.append(('A'.code + (value - 1) % 26).toChar()); value = (value - 1) / 26 }
        return result.reverse().toString()
    }

    // ── Shared OPC helpers ────────────────────────────────────────────────────

    private fun relationship(type: String, target: String): String =
        "$XML_DECL<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"$type\" Target=\"$target\"/></Relationships>"

    /** Root relationships: the main document plus the core-properties part every writer emits. */
    private fun packageRelationships(mainPart: String): String =
        "$XML_DECL<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"$REL_NS/officeDocument\" Target=\"$mainPart\"/>" +
            "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/></Relationships>"

    private fun coreProperties(title: String): String {
        val now = XmlText.nowW3c()
        return "$XML_DECL<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">" +
            "<dc:title>${XmlText.escape(title)}</dc:title><dc:creator>AIRI</dc:creator>" +
            "<dcterms:created xsi:type=\"dcterms:W3CDTF\">$now</dcterms:created><dcterms:modified xsi:type=\"dcterms:W3CDTF\">$now</dcterms:modified></cp:coreProperties>"
    }

    // ── ODF ───────────────────────────────────────────────────────────────────

    private const val ODF_NAMESPACES =
        "xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\" " +
            "xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\" " +
            "xmlns:draw=\"urn:oasis:names:tc:opendocument:xmlns:drawing:1.0\" xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\" " +
            "xmlns:svg=\"urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0\" xmlns:presentation=\"urn:oasis:names:tc:opendocument:xmlns:presentation:1.0\" " +
            "xmlns:xlink=\"http://www.w3.org/1999/xlink\""

    /** Escapes text for `<text:p>`; line breaks inside one value become `<text:line-break/>`. */
    private fun odfText(value: String): String =
        value.split('\n').joinToString("<text:line-break/>") { XmlText.escape(it.trimEnd('\r')) }

    private fun generateOdf(fileName: String, mime: String, kind: String, content: String): GeneratedDocument {
        val extraParts = mutableListOf<Pair<String, String>>()
        val xml = when (kind) {
            "spreadsheet" -> odsContent(content)
            "presentation" -> {
                extraParts += "styles.xml" to odpStyles()
                odpContent(content)
            }
            else -> odtContent(content)
        }
        val bytes = zipBytes { zip ->
            putStoredEntry(zip, "mimetype", mime.toByteArray(StandardCharsets.US_ASCII))
            entry(zip, "content.xml", xml)
            extraParts.forEach { (name, text) -> entry(zip, name, text) }
            val extraEntries = extraParts.joinToString("") { "<manifest:file-entry manifest:full-path=\"${it.first}\" manifest:media-type=\"text/xml\"/>" }
            entry(
                zip, "META-INF/manifest.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?><manifest:manifest xmlns:manifest=\"urn:oasis:names:tc:opendocument:xmlns:manifest:1.0\" manifest:version=\"1.3\">" +
                    "<manifest:file-entry manifest:full-path=\"/\" manifest:version=\"1.3\" manifest:media-type=\"$mime\"/>" +
                    "<manifest:file-entry manifest:full-path=\"content.xml\" manifest:media-type=\"text/xml\"/>$extraEntries</manifest:manifest>",
            )
        }
        return GeneratedDocument(fileName, mime, bytes)
    }

    private fun odtContent(content: String): String {
        val paragraphs = content.lineSequence().joinToString("") { line ->
            val trimmed = line.trimStart()
            val hashes = trimmed.takeWhile { it == '#' }.length
            if (hashes in 1..6 && trimmed.length > hashes && (trimmed[hashes] == ' ' || trimmed[hashes] == '\t')) {
                "<text:h text:outline-level=\"$hashes\">${odfText(trimmed.drop(hashes).trim())}</text:h>"
            } else {
                "<text:p>${odfText(line)}</text:p>"
            }
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document-content $ODF_NAMESPACES office:version=\"1.3\"><office:body><office:text>$paragraphs</office:text></office:body></office:document-content>"
    }

    private fun odsContent(content: String): String {
        val parsed = DelimitedText.parse(content, DelimitedText.detectDelimiter(content))
        parsed.error?.let { throw IllegalArgumentException(it) }
        val rows = parsed.rows.ifEmpty { listOf(listOf("")) }
        val columns = rows.maxOf { it.size }
        val rowXml = rows.joinToString("") { cells ->
            val cellXml = cells.joinToString("") { value ->
                when {
                    value.isEmpty() -> "<table:table-cell/>"
                    isSafeNumber(value) -> "<table:table-cell office:value-type=\"float\" office:value=\"$value\"><text:p>${XmlText.escape(value)}</text:p></table:table-cell>"
                    else -> "<table:table-cell office:value-type=\"string\"><text:p>${odfText(value)}</text:p></table:table-cell>"
                }
            }
            "<table:table-row>$cellXml${"<table:table-cell/>".repeat(columns - cells.size)}</table:table-row>"
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document-content $ODF_NAMESPACES office:version=\"1.3\"><office:body><office:spreadsheet>" +
            "<table:table table:name=\"AIRI\"><table:table-column table:number-columns-repeated=\"$columns\"/>$rowXml</table:table></office:spreadsheet></office:body></office:document-content>"
    }

    private fun odpContent(content: String): String {
        val pages = PptxGenerator.splitSlides(content).mapIndexed { index, slide ->
            val body = slide.lines.joinToString("") { "<text:p>${odfText(it)}</text:p>" }.ifBlank { "<text:p/>" }
            "<draw:page draw:name=\"Slide ${index + 1}\" draw:master-page-name=\"Default\">" +
                "<draw:frame presentation:class=\"title\" svg:x=\"1.4cm\" svg:y=\"0.8cm\" svg:width=\"25.2cm\" svg:height=\"2.6cm\"><draw:text-box><text:p>${odfText(slide.title)}</text:p></draw:text-box></draw:frame>" +
                "<draw:frame presentation:class=\"outline\" svg:x=\"1.4cm\" svg:y=\"3.8cm\" svg:width=\"25.2cm\" svg:height=\"10.5cm\"><draw:text-box>$body</draw:text-box></draw:frame></draw:page>"
        }.joinToString("")
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document-content $ODF_NAMESPACES office:version=\"1.3\"><office:body><office:presentation>$pages</office:presentation></office:body></office:document-content>"
    }

    private fun odpStyles(): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document-styles $ODF_NAMESPACES office:version=\"1.3\"><office:automatic-styles>" +
            "<style:page-layout style:name=\"PM1\"><style:page-layout-properties fo:page-width=\"28cm\" fo:page-height=\"15.75cm\" style:print-orientation=\"landscape\" " +
            "fo:margin-top=\"0cm\" fo:margin-bottom=\"0cm\" fo:margin-left=\"0cm\" fo:margin-right=\"0cm\"/></style:page-layout></office:automatic-styles>" +
            "<office:master-styles><style:master-page style:name=\"Default\" style:page-layout-name=\"PM1\"/></office:master-styles></office:document-styles>"

    // ── EPUB ──────────────────────────────────────────────────────────────────

    private fun generateEpub(fileName: String, content: String): GeneratedDocument {
        val title = fileName.substringBeforeLast('.').ifBlank { "AIRI document" }
        val language = when {
            XmlText.isRtl(content) -> XmlText.rtlLanguage(content).substringBefore('-')
            else -> "und"
        }
        val identifier = "urn:uuid:" + UUID.nameUUIDFromBytes((title + "\u0000" + content).toByteArray(StandardCharsets.UTF_8))
        val modified = XmlText.nowW3c()
        val xhtmlHead = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" lang=\"$language\" xml:lang=\"$language\">" +
            "<head><meta charset=\"utf-8\"/><title>${XmlText.escape(title)}</title></head>"
        val html = "$xhtmlHead<body><h1>${XmlText.escape(title)}</h1>${content.lineSequence().joinToString("") { "<p>${XmlText.escape(it)}</p>" }}</body></html>"
        val nav = "$xhtmlHead<body><nav epub:type=\"toc\" id=\"toc\"><h1>${XmlText.escape(title)}</h1><ol><li><a href=\"content.xhtml\">${XmlText.escape(title)}</a></li></ol></nav></body></html>"
        val container = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>"
        val packageXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"book-id\" xml:lang=\"$language\">" +
            "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"book-id\">$identifier</dc:identifier><dc:title>${XmlText.escape(title)}</dc:title>" +
            "<dc:language>$language</dc:language><meta property=\"dcterms:modified\">$modified</meta></metadata>" +
            "<manifest><item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/><item id=\"content\" href=\"content.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>" +
            "<spine><itemref idref=\"content\"/></spine></package>"
        val bytes = zipBytes { zip ->
            putStoredEntry(zip, "mimetype", "application/epub+zip".toByteArray(StandardCharsets.US_ASCII))
            entry(zip, "META-INF/container.xml", container)
            entry(zip, "OEBPS/content.opf", packageXml)
            entry(zip, "OEBPS/nav.xhtml", nav)
            entry(zip, "OEBPS/content.xhtml", html)
        }
        return GeneratedDocument(fileName, "application/epub+zip", bytes)
    }

    // ── ZIP helpers ───────────────────────────────────────────────────────────

    private fun zipBytes(write: (ZipOutputStream) -> Unit): ByteArray = ByteArrayOutputStream().use { output ->
        ZipOutputStream(output).use(write); output.toByteArray()
    }
    private fun entry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray(StandardCharsets.UTF_8)); zip.closeEntry()
    }
    private fun putStoredEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        val crc = CRC32().apply { update(bytes) }.value
        zip.putNextEntry(ZipEntry(name).apply { method = ZipEntry.STORED; size = bytes.size.toLong(); compressedSize = bytes.size.toLong(); this.crc = crc })
        zip.write(bytes); zip.closeEntry()
    }
    private fun mimeFor(extension: String): String = when (extension) {
        "md" -> "text/markdown"; "csv" -> "text/csv"; "tsv" -> "text/tab-separated-values"; "json" -> "application/json"
        "xml" -> "application/xml"; "html", "htm" -> "text/html"; "yaml", "yml" -> "application/yaml"; else -> "text/plain"
    }
}
