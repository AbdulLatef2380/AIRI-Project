package com.airi.assistant.attachments

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Structural format gate for every generated artifact.
 *
 * Size, SHA-256 and path checks only prove that the bytes on disk are the
 * bytes AIRI wrote. They do not prove that the bytes are a document: a ZIP
 * with a `.pptx` name, a PDF whose cross-reference table points nowhere, or
 * JSON that was damaged by redaction would all pass them. This verifier opens
 * the final bytes and checks the signature, the package parts, the
 * relationships, the declared MIME type and the extension agree, so
 * `verified:true` is only reported for files that are structurally valid.
 *
 * It is a structural check, not a rendering check: it does not claim that
 * Word, PowerPoint or LibreOffice display the file correctly.
 */
object ArtifactFormatVerifier {
    data class Result(val ok: Boolean, val format: String, val problems: List<String>) {
        fun summary(): String = if (ok) "$format verified" else "$format failed verification: ${problems.joinToString("; ")}"

        /** Throws [IllegalArgumentException] with every problem found when the artifact is not valid. */
        fun requireValid(): Result {
            if (!ok) throw IllegalArgumentException(summary())
            return this
        }
    }

    private const val MAX_ENTRIES = 5_000
    private const val MAX_ENTRY_BYTES = 128L * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 256L * 1024 * 1024
    private const val MAX_XML_PART_BYTES = 16 * 1024 * 1024
    private const val MAX_PDF_PAGES = 2_000

    private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PKG_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val S_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val P_NS = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private const val OFFICE_NS = "urn:oasis:names:tc:opendocument:xmlns:office:1.0"
    private const val TABLE_NS = "urn:oasis:names:tc:opendocument:xmlns:table:1.0"
    private const val DRAW_NS = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
    private const val MANIFEST_NS = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0"
    private const val OPF_NS = "http://www.idpf.org/2007/opf"
    private const val EPUB_CONTAINER_NS = "urn:oasis:names:tc:opendocument:xmlns:container"
    private const val DC_NS = "http://purl.org/dc/elements/1.1/"

    private class OoxmlSpec(val mainPart: String, val mainContentType: String, val rootName: String, val rootNamespace: String)

    private val OOXML = mapOf(
        "docx" to OoxmlSpec("word/document.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml", "document", W_NS),
        "xlsx" to OoxmlSpec("xl/workbook.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml", "workbook", S_NS),
        "pptx" to OoxmlSpec("ppt/presentation.xml", "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml", "presentation", P_NS),
    )

    private val ODF_MIME = mapOf(
        "odt" to "application/vnd.oasis.opendocument.text",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "odp" to "application/vnd.oasis.opendocument.presentation",
    )
    private val ODF_BODY = mapOf("odt" to "text", "ods" to "spreadsheet", "odp" to "presentation")

    private val ZIP_MIME_TYPES = setOf("application/zip", "application/x-zip-compressed")
    private val TEXT_EXTENSIONS = setOf("txt", "md", "csv", "tsv", "json", "xml", "html", "htm", "yaml", "yml", "log")
    private val HTML_ELEMENT = Regex("(?is)<(?:!doctype\\s+html|html\\b|head\\b|body\\b|main\\b|section\\b|article\\b|h[1-6]\\b|p\\b|div\\b|span\\b|table\\b|ul\\b|ol\\b)")

    /** Verifies [bytes] as the artifact named [fileName] with declared [mimeType]. */
    fun verify(fileName: String, mimeType: String, bytes: ByteArray): Result {
        val extension = fileName.trim().substringAfterLast('.', "").lowercase()
        val mime = mimeType.substringBefore(';').trim().lowercase()
        val problems = ArrayList<String>()
        val label = extension.ifBlank { "unknown" }
        if (bytes.isEmpty()) return Result(false, label, listOf("artifact is empty"))
        checkMimeMatchesExtension(extension, mime, problems)
        when {
            extension in OOXML -> withPackage(bytes, problems) { verifyOoxml(extension, it, problems) }
            extension in ODF_MIME -> withPackage(bytes, problems) { verifyOdf(extension, it, problems) }
            extension == "epub" -> withPackage(bytes, problems) { verifyEpub(it, problems) }
            extension == "zip" -> withPackage(bytes, problems) { verifyArchive(it, problems) }
            extension == "pdf" -> verifyPdf(bytes, problems)
            extension in TEXT_EXTENSIONS -> verifyText(extension, bytes, problems)
            else -> problems += "no format verifier exists for .$label, so it cannot be reported as verified"
        }
        return Result(problems.isEmpty(), label, problems)
    }

    private fun checkMimeMatchesExtension(extension: String, mime: String, problems: MutableList<String>) {
        if (mime.isEmpty()) {
            problems += "MIME type is missing"
            return
        }
        if (extension == "zip") {
            if (mime !in ZIP_MIME_TYPES) problems += "MIME type $mime does not match .zip"
            return
        }
        val registered = DocumentFormatRegistry.find(null, "file.$extension") ?: return
        if (mime !in registered.mimeTypes) problems += "MIME type $mime does not match .$extension"
    }

    // ── ZIP container ─────────────────────────────────────────────────────────

    private class PartInfo(val name: String, val method: Int)

    private class ZipPackage(val entries: List<PartInfo>, val parts: Map<String, ByteArray>) {
        private val documents = HashMap<String, Document?>()
        fun has(name: String) = entries.any { it.name == name }
        fun text(name: String): ByteArray? = parts[name]
        fun cached(name: String): Pair<Boolean, Document?> = Pair(documents.containsKey(name), documents[name])
        fun remember(name: String, document: Document?) { documents[name] = document }
    }

    private fun withPackage(bytes: ByteArray, problems: MutableList<String>, block: (ZipPackage) -> Unit) {
        val pkg = readPackage(bytes, problems) ?: return
        block(pkg)
    }

    private fun readPackage(bytes: ByteArray, problems: MutableList<String>): ZipPackage? {
        val signature = bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            bytes[2] == 3.toByte() && bytes[3] == 4.toByte()
        if (!signature) {
            problems += "not a ZIP package (missing local file header signature)"
            return null
        }
        if (!hasEndOfCentralDirectory(bytes)) {
            problems += "ZIP central directory is missing or the file is truncated"
            return null
        }
        val entries = ArrayList<PartInfo>()
        val parts = HashMap<String, ByteArray>()
        val seen = HashSet<String>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val entry: ZipEntry = zip.nextEntry ?: break
                    if (entries.size >= MAX_ENTRIES) {
                        problems += "ZIP contains more than $MAX_ENTRIES entries"
                        return null
                    }
                    val name = entry.name
                    if (!isSafeEntryName(name)) {
                        problems += "ZIP entry name is unsafe: ${name.take(80)}"
                        return null
                    }
                    if (!seen.add(name)) {
                        problems += "ZIP contains a duplicate entry: $name"
                        return null
                    }
                    val keep = !entry.isDirectory && isXmlLikeName(name)
                    val sink = if (keep) java.io.ByteArrayOutputStream() else null
                    var size = 0L
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        size += read
                        total += read
                        if (size > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                            problems += "ZIP expands beyond the safety limit (possible zip bomb)"
                            return null
                        }
                        if (sink != null) {
                            if (size > MAX_XML_PART_BYTES) {
                                problems += "XML part $name is larger than $MAX_XML_PART_BYTES bytes"
                                return null
                            }
                            sink.write(buffer, 0, read)
                        }
                    }
                    entries += PartInfo(name, entry.method)
                    if (sink != null) parts[name] = sink.toByteArray()
                }
            }
        } catch (error: java.util.zip.ZipException) {
            problems += "ZIP is corrupt: ${error.message?.take(120)}"
            return null
        } catch (error: java.io.IOException) {
            problems += "ZIP could not be read: ${error.message?.take(120)}"
            return null
        }
        if (entries.isEmpty()) {
            problems += "ZIP contains no entries"
            return null
        }
        return ZipPackage(entries, parts)
    }

    private fun hasEndOfCentralDirectory(bytes: ByteArray): Boolean {
        if (bytes.size < 22) return false
        val lowest = maxOf(0, bytes.size - 22 - 65_535)
        var index = bytes.size - 22
        while (index >= lowest) {
            if (bytes[index] == 'P'.code.toByte() && bytes[index + 1] == 'K'.code.toByte() &&
                bytes[index + 2] == 5.toByte() && bytes[index + 3] == 6.toByte()
            ) return true
            index--
        }
        return false
    }

    private fun isSafeEntryName(name: String): Boolean {
        if (name.isEmpty() || name.length > 512 || name.startsWith("/") || name.contains('\\') || name.contains('\u0000')) return false
        return name.split('/').none { it == ".." || it == "." }
    }

    private fun isXmlLikeName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".xml") || lower.endsWith(".rels") || lower.endsWith(".opf") ||
            lower.endsWith(".xhtml") || lower == "mimetype"
    }

    // ── XML helpers ───────────────────────────────────────────────────────────

    private fun parseXml(name: String, data: ByteArray, problems: MutableList<String>): Document? {
        val text = data.toString(Charsets.UTF_8)
        if (text.contains("<!DOCTYPE", ignoreCase = true) || text.contains("<!ENTITY", ignoreCase = true)) {
            problems += "$name must not declare a DOCTYPE or entities"
            return null
        }
        return try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.isExpandEntityReferences = false
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
            builder.setErrorHandler(DefaultHandler())
            builder.parse(ByteArrayInputStream(data))
        } catch (error: Exception) {
            problems += "$name is not well-formed XML: ${error.message?.lineSequence()?.firstOrNull()?.take(160)}"
            null
        }
    }

    private fun xml(pkg: ZipPackage, name: String, problems: MutableList<String>): Document? {
        val (known, document) = pkg.cached(name)
        if (known) return document
        val data = pkg.text(name)
        if (data == null) {
            problems += "required part is missing: $name"
            return null
        }
        return parseXml(name, data, problems).also { pkg.remember(name, it) }
    }

    /** Every XML-like part must be well-formed, even the ones no structural rule above looks at. */
    private fun parseAll(pkg: ZipPackage, problems: MutableList<String>) {
        pkg.entries.map { it.name }
            .filter { it.endsWith(".xml") || it.endsWith(".rels") || it.endsWith(".opf") || it.endsWith(".xhtml") }
            .forEach { name ->
                if (name in pkg.parts) xml(pkg, name, problems) else problems += "part could not be read: $name"
            }
    }

    private fun elements(document: Document, namespace: String, local: String): List<Element> {
        val nodes = document.getElementsByTagNameNS(namespace, local)
        return (0 until nodes.getLength()).map { nodes.item(it) as Element }
    }

    private fun resolve(baseDirectory: String, target: String): String {
        val clean = target.substringBefore('#')
        if (clean.startsWith("/")) return clean.trimStart('/')
        val segments = ArrayList<String>()
        for (segment in (baseDirectory + clean).split('/')) {
            if (segment.isEmpty() || segment == ".") continue
            if (segment == "..") {
                if (segments.isNotEmpty()) segments.removeAt(segments.size - 1)
            } else {
                segments.add(segment)
            }
        }
        return segments.joinToString("/")
    }

    /** `a/b/_rels/c.xml.rels` describes relationships of `a/b/c.xml`, whose directory is `a/b/`. */
    private fun sourceDirectory(relsName: String): String =
        if (relsName.contains("_rels/")) relsName.substringBeforeLast("_rels/") else ""

    private data class Relationship(val id: String, val type: String, val target: String, val external: Boolean)

    private fun relationships(pkg: ZipPackage, relsName: String, problems: MutableList<String>): List<Relationship> {
        val document = xml(pkg, relsName, problems) ?: return emptyList()
        return elements(document, PKG_REL_NS, "Relationship").map {
            Relationship(it.getAttribute("Id"), it.getAttribute("Type"), it.getAttribute("Target"), it.getAttribute("TargetMode").equals("External", true))
        }
    }

    // ── OOXML ─────────────────────────────────────────────────────────────────

    private fun verifyOoxml(extension: String, pkg: ZipPackage, problems: MutableList<String>) {
        val spec = OOXML.getValue(extension)
        verifyContentTypes(pkg, spec, problems)
        parseAll(pkg, problems)
        val rootRelationships = relationships(pkg, "_rels/.rels", problems)
        val main = rootRelationships.firstOrNull { it.type.endsWith("/officeDocument") }
        if (main == null) {
            problems += "_rels/.rels has no officeDocument relationship"
        } else if (resolve("", main.target) != spec.mainPart) {
            problems += "officeDocument relationship points to ${main.target}, expected ${spec.mainPart}"
        }
        // Every relationship part must resolve all of its internal targets.
        pkg.entries.map { it.name }.filter { it.endsWith(".rels") }.forEach { relsName ->
            val directory = sourceDirectory(relsName)
            relationships(pkg, relsName, problems).filterNot { it.external }.forEach { rel ->
                val target = resolve(directory, rel.target)
                if (!pkg.has(target)) problems += "$relsName: relationship ${rel.id} targets a missing part: $target"
            }
        }
        val mainDocument = xml(pkg, spec.mainPart, problems) ?: return
        val root = mainDocument.documentElement
        if (root.localName != spec.rootName || root.namespaceURI != spec.rootNamespace) {
            problems += "${spec.mainPart} root element is ${root.localName}, expected ${spec.rootName}"
            return
        }
        when (extension) {
            "docx" -> if (elements(mainDocument, W_NS, "body").size != 1) problems += "word/document.xml must contain exactly one body"
            "xlsx" -> verifyXlsx(pkg, mainDocument, problems)
            "pptx" -> verifyPptx(pkg, mainDocument, problems)
        }
    }

    private fun verifyContentTypes(pkg: ZipPackage, spec: OoxmlSpec, problems: MutableList<String>) {
        val document = xml(pkg, "[Content_Types].xml", problems) ?: return
        val defaults = elements(document, CT_NS, "Default").map { it.getAttribute("Extension").lowercase() }.toSet()
        val overrides = elements(document, CT_NS, "Override").associate { it.getAttribute("PartName").trimStart('/') to it.getAttribute("ContentType") }
        overrides.keys.filterNot { pkg.has(it) }.forEach { problems += "[Content_Types].xml declares a missing part: $it" }
        val main = overrides[spec.mainPart]
        if (main != spec.mainContentType) problems += "${spec.mainPart} has content type ${main ?: "none"}, expected ${spec.mainContentType}"
        pkg.entries.map { it.name }
            .filterNot { it.endsWith("/") || it == "[Content_Types].xml" }
            .filter { it !in overrides && it.substringAfterLast('.', "").lowercase() !in defaults }
            .forEach { problems += "part has no content type: $it" }
    }

    private fun verifyXlsx(pkg: ZipPackage, workbook: Document, problems: MutableList<String>) {
        val sheets = elements(workbook, S_NS, "sheet")
        if (sheets.isEmpty()) {
            problems += "xl/workbook.xml declares no worksheet"
            return
        }
        val rels = relationships(pkg, "xl/_rels/workbook.xml.rels", problems).associateBy { it.id }
        sheets.forEach { sheet ->
            val id = sheet.getAttributeNS(REL_NS, "id")
            val rel = rels[id]
            if (rel == null) {
                problems += "worksheet ${sheet.getAttribute("name")} has no relationship $id"
                return@forEach
            }
            val part = resolve("xl/", rel.target)
            val document = xml(pkg, part, problems) ?: return@forEach
            if (document.documentElement.localName != "worksheet") problems += "$part is not a worksheet"
        }
    }

    private fun verifyPptx(pkg: ZipPackage, presentation: Document, problems: MutableList<String>) {
        val rels = relationships(pkg, "ppt/_rels/presentation.xml.rels", problems).associateBy { it.id }
        val slideIds = elements(presentation, P_NS, "sldId")
        if (slideIds.isEmpty()) problems += "presentation declares no slide"
        slideIds.forEach { slideId ->
            val rel = rels[slideId.getAttributeNS(REL_NS, "id")]
            if (rel == null || !rel.type.endsWith("/slide")) {
                problems += "presentation slide ${slideId.getAttribute("id")} has no slide relationship"
                return@forEach
            }
            val slidePart = resolve("ppt/", rel.target)
            val slideRels = relationships(pkg, "ppt/slides/_rels/${slidePart.substringAfterLast('/')}.rels", problems)
            if (slideRels.none { it.type.endsWith("/slideLayout") }) problems += "$slidePart has no slide layout relationship"
        }
        val masterIds = elements(presentation, P_NS, "sldMasterId")
        if (masterIds.isEmpty()) problems += "presentation declares no slide master"
        val masterRel = rels.values.firstOrNull { it.type.endsWith("/slideMaster") }
        if (masterRel == null) {
            problems += "presentation has no slide master relationship"
            return
        }
        val masterPart = resolve("ppt/", masterRel.target)
        val masterRels = relationships(pkg, "ppt/slideMasters/_rels/${masterPart.substringAfterLast('/')}.rels", problems)
        if (masterRels.none { it.type.endsWith("/theme") }) problems += "$masterPart has no theme relationship"
        if (masterRels.none { it.type.endsWith("/slideLayout") }) problems += "$masterPart has no slide layout relationship"
    }

    // ── ODF ───────────────────────────────────────────────────────────────────

    private fun verifyOdf(extension: String, pkg: ZipPackage, problems: MutableList<String>) {
        val expectedMime = ODF_MIME.getValue(extension)
        val first = pkg.entries.first()
        if (first.name != "mimetype") problems += "ODF mimetype must be the first ZIP entry (found ${first.name})"
        else if (first.method != ZipEntry.STORED) problems += "ODF mimetype entry must be stored without compression"
        val mimeEntry = pkg.text("mimetype")?.toString(Charsets.US_ASCII)
        if (mimeEntry != expectedMime) problems += "ODF mimetype is ${mimeEntry ?: "missing"}, expected $expectedMime"
        val manifest = xml(pkg, "META-INF/manifest.xml", problems)
        if (manifest != null) {
            val entries = elements(manifest, MANIFEST_NS, "file-entry")
            val root = entries.firstOrNull { it.getAttributeNS(MANIFEST_NS, "full-path") == "/" }
            if (root == null) problems += "manifest has no root entry"
            else if (root.getAttributeNS(MANIFEST_NS, "media-type") != expectedMime) problems += "manifest root media type does not match $expectedMime"
            entries.map { it.getAttributeNS(MANIFEST_NS, "full-path") }.filter { it != "/" }.forEach { path ->
                val exists = if (path.endsWith("/")) pkg.entries.any { it.name.startsWith(path) } else pkg.has(path)
                if (!exists) problems += "manifest lists a missing part: $path"
            }
            if (entries.none { it.getAttributeNS(MANIFEST_NS, "full-path") == "content.xml" }) problems += "manifest does not list content.xml"
        }
        val content = xml(pkg, "content.xml", problems) ?: return
        if (content.documentElement.localName != "document-content" || content.documentElement.namespaceURI != OFFICE_NS) {
            problems += "content.xml root must be office:document-content"
            return
        }
        val body = elements(content, OFFICE_NS, "body").firstOrNull()
        val bodyKind = ODF_BODY.getValue(extension)
        if (body == null || elements(content, OFFICE_NS, bodyKind).isEmpty()) {
            problems += "content.xml has no office:$bodyKind body"
            return
        }
        when (extension) {
            "ods" -> if (elements(content, TABLE_NS, "table").isEmpty() || elements(content, TABLE_NS, "table-row").isEmpty()) problems += "spreadsheet has no table rows"
            "odp" -> if (elements(content, DRAW_NS, "page").isEmpty()) problems += "presentation has no draw:page"
        }
        parseAll(pkg, problems)
    }

    // ── EPUB ──────────────────────────────────────────────────────────────────

    private fun verifyEpub(pkg: ZipPackage, problems: MutableList<String>) {
        val first = pkg.entries.first()
        if (first.name != "mimetype") problems += "EPUB mimetype must be the first ZIP entry (found ${first.name})"
        else if (first.method != ZipEntry.STORED) problems += "EPUB mimetype entry must be stored without compression"
        if (pkg.text("mimetype")?.toString(Charsets.US_ASCII) != "application/epub+zip") problems += "EPUB mimetype must be application/epub+zip"
        val container = xml(pkg, "META-INF/container.xml", problems) ?: return
        val rootfile = elements(container, EPUB_CONTAINER_NS, "rootfile").firstOrNull()
        val opfPath = rootfile?.getAttribute("full-path").orEmpty()
        if (opfPath.isBlank() || !pkg.has(opfPath)) {
            problems += "container.xml points to a missing package document: $opfPath"
            return
        }
        val opf = xml(pkg, opfPath, problems) ?: return
        val opfRoot = opf.documentElement
        if (opfRoot.localName != "package" || opfRoot.namespaceURI != OPF_NS) {
            problems += "$opfPath root must be opf:package"
            return
        }
        val directory = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        listOf("identifier", "title", "language").forEach { name ->
            if (elements(opf, DC_NS, name).none { it.textContent.isNotBlank() }) problems += "EPUB metadata is missing dc:$name"
        }
        val items = elements(opf, OPF_NS, "item")
        val itemIds = HashSet<String>()
        items.forEach { item ->
            if (!itemIds.add(item.getAttribute("id"))) problems += "EPUB manifest has duplicate id ${item.getAttribute("id")}"
            val href = item.getAttribute("href")
            if (!pkg.has(resolve(directory, href))) problems += "EPUB manifest item is missing: $href"
        }
        val spine = elements(opf, OPF_NS, "itemref")
        if (spine.isEmpty()) problems += "EPUB spine is empty"
        spine.filter { it.getAttribute("idref") !in itemIds }.forEach { problems += "EPUB spine references an unknown item: ${it.getAttribute("idref")}" }
        if (opfRoot.getAttribute("version").startsWith("3")) {
            if (items.none { " ${it.getAttribute("properties")} ".contains(" nav ") }) problems += "EPUB 3 requires a navigation document (properties=\"nav\")"
            val modified = elements(opf, OPF_NS, "meta").any { it.getAttribute("property") == "dcterms:modified" && it.textContent.isNotBlank() }
            if (!modified) problems += "EPUB 3 requires a dcterms:modified meta element"
        }
        parseAll(pkg, problems)
    }

    // ── Plain ZIP archives (compress_files, generate_app) ─────────────────────

    private fun verifyArchive(pkg: ZipPackage, problems: MutableList<String>) {
        if (pkg.entries.none { !it.name.endsWith("/") }) problems += "archive contains no files"
    }

    // ── PDF ───────────────────────────────────────────────────────────────────

    private fun verifyPdf(bytes: ByteArray, problems: MutableList<String>) {
        val text = String(bytes, Charsets.ISO_8859_1)
        if (!text.startsWith("%PDF-")) {
            problems += "missing %PDF- header"
            return
        }
        val tail = text.substring(maxOf(0, text.length - 1_024))
        if (!tail.trimEnd().endsWith("%%EOF")) problems += "missing %%EOF trailer"
        val startXref = Regex("startxref\\s+(\\d+)").findAll(tail).lastOrNull()?.groupValues?.get(1)?.toLongOrNull()
        if (startXref == null || startXref < 0 || startXref >= text.length) {
            problems += "startxref does not point inside the file"
            return
        }
        val offset = startXref.toInt()
        if (text.startsWith("xref", offset)) {
            verifyClassicXref(text, offset, problems)
        } else if (!Regex("\\A\\d+\\s+\\d+\\s+obj").containsMatchIn(text.substring(offset, minOf(text.length, offset + 32))) ||
            !Regex("/Type\\s*/XRef").containsMatchIn(text.substring(offset, minOf(text.length, offset + 512)))
        ) {
            problems += "startxref points to neither an xref table nor an xref stream"
        }
    }

    private fun verifyClassicXref(text: String, offset: Int, problems: MutableList<String>) {
        val trailerIndex = text.indexOf("trailer", offset)
        if (trailerIndex < 0) {
            problems += "xref table has no trailer"
            return
        }
        val lines = text.substring(offset + 4, trailerIndex).lines().map { it.trim() }.filter { it.isNotEmpty() }
        val offsets = HashMap<Int, Long>()
        var cursor = 0
        while (cursor < lines.size) {
            val header = lines[cursor].split(Regex("\\s+"))
            val first = header.getOrNull(0)?.toIntOrNull()
            val count = header.getOrNull(1)?.toIntOrNull()
            if (header.size != 2 || first == null || count == null || count < 0 || cursor + count >= lines.size) {
                problems += "xref subsection header is malformed: ${lines[cursor].take(40)}"
                return
            }
            for (i in 0 until count) {
                val fields = lines[cursor + 1 + i].split(Regex("\\s+"))
                val entryOffset = fields.getOrNull(0)?.toLongOrNull()
                if (fields.size < 3 || entryOffset == null) {
                    problems += "xref entry is malformed: ${lines[cursor + 1 + i].take(40)}"
                    return
                }
                if (fields[2] == "n") offsets[first + i] = entryOffset
            }
            cursor += 1 + count
        }
        offsets.forEach { (number, entryOffset) ->
            val position = entryOffset.toInt()
            if (entryOffset < 0 || position >= text.length || !Regex("\\A$number\\s+\\d+\\s+obj").containsMatchIn(text.substring(position, minOf(text.length, position + 24)))) {
                problems += "xref entry for object $number does not point at that object"
            }
        }
        val trailer = text.substring(trailerIndex, minOf(text.length, trailerIndex + 512))
        val size = Regex("/Size\\s+(\\d+)").find(trailer)?.groupValues?.get(1)?.toIntOrNull()
        val root = Regex("/Root\\s+(\\d+)\\s+\\d+\\s+R").find(trailer)?.groupValues?.get(1)?.toIntOrNull()
        if (size == null || offsets.keys.any { it >= size }) problems += "trailer /Size is missing or smaller than the highest object number"
        if (root == null || root !in offsets) problems += "trailer /Root does not reference an existing object"
        val pages = Regex("/Type\\s*/Page\\b").findAll(text).count()
        if (pages < 1) problems += "PDF contains no page object"
        if (pages > MAX_PDF_PAGES) problems += "PDF has more than $MAX_PDF_PAGES pages"
    }

    // ── Text formats ──────────────────────────────────────────────────────────

    private fun verifyText(extension: String, bytes: ByteArray, problems: MutableList<String>) {
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (error: CharacterCodingException) {
            problems += "content is not valid UTF-8"
            return
        }
        if (text.isBlank()) {
            problems += "content is blank"
            return
        }
        if (text.contains('\u0000')) {
            problems += "content contains NUL characters"
            return
        }
        when (extension) {
            "json" -> jsonProblem(text)?.let { problems += it }
            "csv" -> DelimitedText.validate(text, ',')?.let { problems += it }
            "tsv" -> DelimitedText.validate(text, '\t')?.let { problems += it }
            "html", "htm" -> if (!HTML_ELEMENT.containsMatchIn(text)) problems += "HTML content must contain a document or content element"
            "xml" -> parseXml("XML content", text.toByteArray(Charsets.UTF_8), problems)
            "yaml", "yml" -> if (text.lineSequence().any { it.startsWith("\t") }) problems += "YAML must not indent with tabs"
        }
    }

    /** Strict JSON (no comments, single quotes, unquoted names or trailing content). */
    private fun jsonProblem(text: String): String? = try {
        val reader = JsonReader(StringReader(text))
        Gson().getAdapter(JsonElement::class.java).read(reader)
        if (reader.peek() != JsonToken.END_DOCUMENT) "JSON artifact contains trailing content" else null
    } catch (error: Exception) {
        "content is not valid JSON: ${error.message?.lineSequence()?.firstOrNull()?.take(160)}"
    }
}
