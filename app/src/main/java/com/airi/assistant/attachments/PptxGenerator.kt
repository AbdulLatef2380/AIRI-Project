package com.airi.assistant.attachments

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Dependency-free PPTX writer for text slides.
 *
 * The package follows the parts PowerPoint requires: a master that owns a
 * theme, a layout with title/content placeholders, `presProps`/`viewProps`/
 * `tableStyles`, document properties and explicit relationships for each of
 * them. Slides are never truncated silently: long bodies continue on a
 * numbered follow-up slide and more than [MAX_SLIDES] slides is rejected.
 */
object PptxGenerator {
    data class Generated(val fileName: String, val mimeType: String, val bytes: ByteArray, val slideCount: Int)

    const val MAX_SLIDES = 100
    const val MAX_CONTENT_CHARS = 2_000_000
    private const val MAX_BODY_LINES_PER_SLIDE = 14

    const val MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    private const val CT = "application/vnd.openxmlformats-officedocument.presentationml"
    private const val PML = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private const val DML = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PKG_REL = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
    private const val GROUP_PROPS = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
        "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"
    private val SLIDE_SEPARATOR = Regex("(?m)^\\s*---+\\s*$")
    private val LEADING_MARKER = Regex("^\\s*(?:[-*\u2022]\\s+|#{1,6}\\s+)")
    private val LEADING_HASHES = Regex("^\\s*#{1,6}\\s*")

    /** One slide's worth of text; shared with the ODP writer so both formats split content identically. */
    internal class SlideModel(val title: String, val lines: List<String>)

    /** AIRI colour packs. Without the directive line the deck is exactly the plain one. */
    internal enum class Pack(val id: String, val background: String, val text: String, val accent: String) {
        NIGHT("night", "121416", "F1F3F4", "5BB8C9"),
        CLOUD("cloud", "EAF3F8", "0F2A40", "0369A1"),
        PALM("palm", "0F2A24", "EEF5F1", "E0B354"),
        SAND("sand", "F3EBDD", "2B2118", "B5652A"),
        SEA("sea", "E6F0EE", "10303A", "0F766E"),
        BRICK("brick", "7C2D12", "FFF4EC", "F2C14E"),
        ROSE("rose", "FBEFF0", "3A1620", "9F1239"),
        PAPER("paper", "F7F5F0", "16181D", "C2410C"),
        NILE("nile", "0E2A35", "EAF4F4", "E0A84A"),
    }

    private val PACK_LINE = Regex("\\A\\s*@airi-theme:[ \\t]*([A-Za-z]*)[^\\n]*\\n?")

    internal fun packOf(content: String): Pack? =
        PACK_LINE.find(content)?.groupValues?.get(1)?.let { id -> Pack.entries.firstOrNull { it.id == id.lowercase() } }

    private fun themeXml(pack: Pack?): String {
        if (pack == null) return THEME_XML
        return listOf("dk1" to pack.text, "lt1" to pack.background, "accent1" to pack.accent)
            .fold(THEME_XML) { xml, (slot, colour) ->
                xml.replace(Regex("<a:$slot>.*?</a:$slot>", RegexOption.DOT_MATCHES_ALL), "<a:$slot><a:srgbClr val=\"$colour\"/></a:$slot>")
            }
    }

    /** AIRI's thread: a hairline with a dot marking how far the deck has come; mirrored for RTL. */
    private fun thread(number: Int, total: Int, rtl: Boolean): String {
        val start = 838200L
        val width = 10515600L
        val dot = 137160L
        val progress = if (total < 2) 0L else (width - dot) * (number - 1) / (total - 1)
        val x = if (rtl) start + width - dot - progress else start + progress
        return shape(90, "rect", start, 6492240L, width, 12700L) + shape(91, "ellipse", x, 6430010L, dot, dot)
    }

    private fun shape(id: Int, geometry: String, x: Long, y: Long, cx: Long, cy: Long) =
        "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"Thread $id\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr>" +
            "<a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"$geometry\"><a:avLst/></a:prstGeom>" +
            "<a:solidFill><a:schemeClr val=\"accent1\"/></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr></p:sp>"

    /** Splits `---`-separated content into slides, continuing long bodies on numbered slides. */
    internal fun splitSlides(content: String): List<SlideModel> {
        require(content.length <= MAX_CONTENT_CHARS) { "Presentation content is too large" }
        val slides = content.replaceFirst(PACK_LINE, "").split(SLIDE_SEPARATOR)
            .filter { it.isNotBlank() }
            .flatMap(::toSlides)
        require(slides.isNotEmpty()) { "Presentation must contain at least one slide" }
        require(slides.size <= MAX_SLIDES) {
            "Presentation expands to ${slides.size} slides; the limit is $MAX_SLIDES. Shorten it or split it into several files."
        }
        return slides
    }

    fun generate(fileName: String, content: String): Generated {
        val safeName = fileName.trim().substringAfterLast('/').substringAfterLast('\\')
        require(safeName.isNotBlank()) { "A file name is required" }
        val slides = splitSlides(content)
        val pack = packOf(content)
        val modified = XmlText.nowW3c()
        val bytes = zipBytes { zip ->
            entry(zip, "[Content_Types].xml", contentTypes(slides.size))
            entry(zip, "_rels/.rels", packageRelationships())
            entry(zip, "docProps/core.xml", coreProperties(safeName, modified))
            entry(zip, "docProps/app.xml", appProperties(slides.size))
            entry(zip, "ppt/presentation.xml", presentation(slides.size))
            entry(zip, "ppt/_rels/presentation.xml.rels", presentationRelationships(slides.size))
            entry(zip, "ppt/slideMasters/slideMaster1.xml", SLIDE_MASTER_XML)
            entry(zip, "ppt/slideMasters/_rels/slideMaster1.xml.rels", slideMasterRelationships())
            entry(zip, "ppt/slideLayouts/slideLayout1.xml", SLIDE_LAYOUT_XML)
            entry(zip, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", relationships(listOf(Triple("rId1", "$REL/slideMaster", "../slideMasters/slideMaster1.xml"))))
            entry(zip, "ppt/theme/theme1.xml", themeXml(pack))
            entry(zip, "ppt/presProps.xml", "$DECL<p:presentationPr xmlns:a=\"$DML\" xmlns:r=\"$REL\" xmlns:p=\"$PML\"/>")
            entry(zip, "ppt/viewProps.xml", viewProps())
            entry(zip, "ppt/tableStyles.xml", "$DECL<a:tblStyleLst xmlns:a=\"$DML\" def=\"{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}\"/>")
            slides.forEachIndexed { index, model ->
                val number = index + 1
                val xml = if (pack == null) slide(model, number) else {
                    val rtl = XmlText.isRtl(slides.first().title)
                    designedSlide(model, number, rtl, thread(number, slides.size, rtl))
                }
                entry(zip, "ppt/slides/slide$number.xml", xml)
                entry(zip, "ppt/slides/_rels/slide$number.xml.rels", relationships(listOf(Triple("rId1", "$REL/slideLayout", "../slideLayouts/slideLayout1.xml"))))
            }
        }
        return Generated(safeName, MIME, bytes, slides.size)
    }

    /** Splits one `---` section into one or more slides (title = first non-blank line). */
    private fun toSlides(section: String): List<SlideModel> {
        val lines = section.trim().lines()
        val title = lines.first { it.isNotBlank() }.replace(LEADING_HASHES, "").trim().ifBlank { "Slide" }
        val body = lines.dropWhile { it.isBlank() }.drop(1)
            .map { it.replace(LEADING_MARKER, "").trimEnd() }
            .filter { it.isNotBlank() }
        if (body.size <= MAX_BODY_LINES_PER_SLIDE) return listOf(SlideModel(title, body))
        val chunks = body.chunked(MAX_BODY_LINES_PER_SLIDE)
        return chunks.mapIndexed { index, chunk -> SlideModel("$title (${index + 1}/${chunks.size})", chunk) }
    }

    private fun contentTypes(count: Int): String = buildString {
        append(DECL)
        append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        append(overrideEntry("/ppt/presentation.xml", "$CT.presentation.main+xml"))
        append(overrideEntry("/ppt/slideMasters/slideMaster1.xml", "$CT.slideMaster+xml"))
        append(overrideEntry("/ppt/slideLayouts/slideLayout1.xml", "$CT.slideLayout+xml"))
        append(overrideEntry("/ppt/theme/theme1.xml", "application/vnd.openxmlformats-officedocument.theme+xml"))
        append(overrideEntry("/ppt/presProps.xml", "$CT.presProps+xml"))
        append(overrideEntry("/ppt/viewProps.xml", "$CT.viewProps+xml"))
        append(overrideEntry("/ppt/tableStyles.xml", "$CT.tableStyles+xml"))
        append(overrideEntry("/docProps/core.xml", "application/vnd.openxmlformats-package.core-properties+xml"))
        append(overrideEntry("/docProps/app.xml", "application/vnd.openxmlformats-officedocument.extended-properties+xml"))
        repeat(count) { append(overrideEntry("/ppt/slides/slide${it + 1}.xml", "$CT.slide+xml")) }
        append("</Types>")
    }

    private fun overrideEntry(part: String, contentType: String) = "<Override PartName=\"$part\" ContentType=\"$contentType\"/>"

    private fun packageRelationships() = relationships(
        listOf(
            Triple("rId1", "$REL/officeDocument", "ppt/presentation.xml"),
            Triple("rId2", "http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties", "docProps/core.xml"),
            Triple("rId3", "$REL/extended-properties", "docProps/app.xml"),
        ),
    )

    private fun presentation(count: Int): String = buildString {
        append(DECL)
        append("<p:presentation xmlns:a=\"$DML\" xmlns:r=\"$REL\" xmlns:p=\"$PML\" saveSubsetFonts=\"1\">")
        append("<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:sldIdLst>")
        repeat(count) { append("<p:sldId id=\"${256 + it}\" r:id=\"rId${it + 2}\"/>") }
        append("</p:sldIdLst><p:sldSz cx=\"12192000\" cy=\"6858000\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/>")
        append("<p:defaultTextStyle><a:defPPr><a:defRPr lang=\"en-US\"/></a:defPPr>")
        append("<a:lvl1pPr marL=\"0\" algn=\"l\" defTabSz=\"914400\" rtl=\"0\" eaLnBrk=\"1\" latinLnBrk=\"0\" hangingPunct=\"1\">")
        append("<a:defRPr sz=\"1800\" kern=\"1200\"><a:solidFill><a:schemeClr val=\"tx1\"/></a:solidFill>")
        append("<a:latin typeface=\"+mn-lt\"/><a:ea typeface=\"+mn-ea\"/><a:cs typeface=\"+mn-cs\"/></a:defRPr></a:lvl1pPr></p:defaultTextStyle>")
        append("</p:presentation>")
    }

    private fun presentationRelationships(count: Int): String {
        val items = mutableListOf(Triple("rId1", "$REL/slideMaster", "slideMasters/slideMaster1.xml"))
        repeat(count) { items += Triple("rId${it + 2}", "$REL/slide", "slides/slide${it + 1}.xml") }
        items += Triple("rId${count + 2}", "$REL/presProps", "presProps.xml")
        items += Triple("rId${count + 3}", "$REL/viewProps", "viewProps.xml")
        items += Triple("rId${count + 4}", "$REL/theme", "theme/theme1.xml")
        items += Triple("rId${count + 5}", "$REL/tableStyles", "tableStyles.xml")
        return relationships(items)
    }

    private fun slideMasterRelationships() = relationships(
        listOf(
            Triple("rId1", "$REL/slideLayout", "../slideLayouts/slideLayout1.xml"),
            Triple("rId2", "$REL/theme", "../theme/theme1.xml"),
        ),
    )

    private fun viewProps() = "$DECL<p:viewPr xmlns:a=\"$DML\" xmlns:r=\"$REL\" xmlns:p=\"$PML\"><p:normalViewPr>" +
        "<p:restoredLeft sz=\"15620\"/><p:restoredTop sz=\"94660\"/></p:normalViewPr><p:gridSpacing cx=\"76200\" cy=\"76200\"/></p:viewPr>"

    private fun slide(model: SlideModel, number: Int): String {
        val count = model.lines.size
        val bodySize = when {
            count <= 6 -> 2800
            count <= 10 -> 2400
            count <= 14 -> 2000
            else -> 1600
        }
        val title = placeholder(2, "Title $number", "type=\"title\"", paragraph(model.title, 4000))
        val bodyParagraphs = if (model.lines.isEmpty()) "<a:p><a:endParaRPr lang=\"en-US\"/></a:p>"
        else model.lines.joinToString("") { paragraph(it, bodySize) }
        val body = placeholder(3, "Content $number", "idx=\"1\"", bodyParagraphs)
        return "$DECL<p:sld xmlns:a=\"$DML\" xmlns:r=\"$REL\" xmlns:p=\"$PML\"><p:cSld><p:spTree>$GROUP_PROPS$title$body</p:spTree></p:cSld>" +
            "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
    }

    /** A themed slide, laid out by [SlideDesign]. Text stays editable and in reading order. */
    private fun designedSlide(model: SlideModel, number: Int, rtl: Boolean, decoration: String): String {
        val page = SlideDesign.page(number - 1, model.title, model.lines)
        fun left(x: Long, width: Long) = if (rtl) SlideDesign.WIDTH - x - width else x
        fun frame(x: Long, y: Long, cx: Long, cy: Long) =
            "<a:xfrm><a:off x=\"${left(x, cx)}\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>"
        fun text(words: SlideDesign.Words): String {
            val own = XmlText.isRtl(words.text)
            val properties = "<a:pPr algn=\"${if (rtl) "r" else "l"}\" rtl=\"${if (own) 1 else 0}\"><a:buNone/></a:pPr>"
            val language = if (own) " lang=\"${XmlText.rtlLanguage(words.text)}\"" else ""
            val colour = if (words.ink == SlideDesign.Ink.ACCENT) "<a:solidFill><a:schemeClr val=\"accent1\"/></a:solidFill>" else ""
            return "<a:p>$properties<a:r><a:rPr$language sz=\"${words.points * 100}\" dirty=\"0\">$colour</a:rPr>" +
                "<a:t>${XmlText.escape(words.text)}</a:t></a:r></a:p>"
        }
        fun box(id: Int, words: SlideDesign.Words) =
            "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"Text $id\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>" +
                "<p:spPr>${frame(words.x, words.y, words.w, words.h)}<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr>" +
                "<p:txBody><a:bodyPr wrap=\"square\"><a:normAutofit/></a:bodyPr><a:lstStyle/>${text(words)}</p:txBody></p:sp>"
        fun holder(id: Int, name: String, ph: String, x: Long, y: Long, cx: Long, cy: Long, anchor: String, paragraphs: String) =
            "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"$name\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr>" +
                "<p:nvPr><p:ph $ph/></p:nvPr></p:nvSpPr><p:spPr>${frame(x, y, cx, cy)}</p:spPr>" +
                "<p:txBody><a:bodyPr anchor=\"$anchor\"><a:normAutofit/></a:bodyPr><a:lstStyle/>$paragraphs</p:txBody></p:sp>"

        val blocks = page.blocks.mapIndexed { index, block ->
            val id = 10 + index
            val alpha = if (block.alpha < 100) "<a:alpha val=\"${block.alpha * 1000}\"/>" else ""
            "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"Block $id\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>" +
                "<p:spPr>${frame(block.x, block.y, block.w, block.h)}<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>" +
                "<a:solidFill><a:schemeClr val=\"accent1\">$alpha</a:schemeClr></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr></p:sp>"
        }.joinToString("")
        val title = page.title
        val anchor = if (page.layout == SlideDesign.Layout.COVER) "t" else "b"
        val heading = holder(2, "Title $number", "type=\"title\"", title.x, title.y, title.w, title.h, anchor, text(title))
        val body = if (page.layout == SlideDesign.Layout.LIST && model.lines.isNotEmpty()) {
            val size = when {
                model.lines.size <= 6 -> 2400
                model.lines.size <= 10 -> 2000
                else -> 1600
            }
            holder(
                3, "Content $number", "idx=\"1\"", title.x, 1920240L, title.w, 4389120L, "t",
                model.lines.joinToString("") { paragraph(it, size) },
            )
        } else page.words.mapIndexed { index, words -> box(30 + index, words) }.joinToString("")
        // Blocks first, so the text sits on the cards.
        return "$DECL<p:sld xmlns:a=\"$DML\" xmlns:r=\"$REL\" xmlns:p=\"$PML\"><p:cSld><p:spTree>" +
            "$GROUP_PROPS$blocks$heading$body$decoration</p:spTree></p:cSld>" +
            "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
    }

    private fun placeholder(id: Int, name: String, ph: String, paragraphs: String) =
        "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"${XmlText.escape(name)}\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph $ph/></p:nvPr></p:nvSpPr><p:spPr/>" +
            "<p:txBody><a:bodyPr><a:normAutofit/></a:bodyPr><a:lstStyle/>$paragraphs</p:txBody></p:sp>"

    /** One paragraph; right-to-left text gets explicit direction, alignment and language. */
    private fun paragraph(text: String, size: Int): String {
        val rtl = XmlText.isRtl(text)
        val properties = if (rtl) "<a:pPr algn=\"r\" rtl=\"1\"/>" else ""
        val language = if (rtl) " lang=\"${XmlText.rtlLanguage(text)}\"" else ""
        return "<a:p>$properties<a:r><a:rPr$language sz=\"$size\" dirty=\"0\"/><a:t>${XmlText.escape(text)}</a:t></a:r></a:p>"
    }

    private fun coreProperties(fileName: String, modified: String) = "$DECL<cp:coreProperties " +
        "xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
        "xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">" +
        "<dc:title>${XmlText.escape(fileName)}</dc:title><dc:creator>AIRI</dc:creator>" +
        "<dcterms:created xsi:type=\"dcterms:W3CDTF\">$modified</dcterms:created><dcterms:modified xsi:type=\"dcterms:W3CDTF\">$modified</dcterms:modified></cp:coreProperties>"

    private fun appProperties(slides: Int) = "$DECL<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\">" +
        "<Application>AIRI</Application><Slides>$slides</Slides></Properties>"

    private fun relationships(items: List<Triple<String, String, String>>): String = buildString {
        append(DECL)
        append("<Relationships xmlns=\"$PKG_REL\">")
        items.forEach { (id, type, target) -> append("<Relationship Id=\"$id\" Type=\"$type\" Target=\"$target\"/>") }
        append("</Relationships>")
    }

    private fun zipBytes(write: (ZipOutputStream) -> Unit): ByteArray =
        ByteArrayOutputStream().use { output -> ZipOutputStream(output).use(write); output.toByteArray() }

    private fun entry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(StandardCharsets.UTF_8))
        zip.closeEntry()
    }

    // ── Static OOXML parts (validated with python-pptx and LibreOffice) ─────────────
    private val THEME_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="AIRI">
<a:themeElements>
<a:clrScheme name="AIRI">
<a:dk1>
<a:sysClr val="windowText" lastClr="000000"/>
</a:dk1>
<a:lt1>
<a:sysClr val="window" lastClr="FFFFFF"/>
</a:lt1>
<a:dk2>
<a:srgbClr val="1F2937"/>
</a:dk2>
<a:lt2>
<a:srgbClr val="F9FAFB"/>
</a:lt2>
<a:accent1>
<a:srgbClr val="0F766E"/>
</a:accent1>
<a:accent2>
<a:srgbClr val="0EA5E9"/>
</a:accent2>
<a:accent3>
<a:srgbClr val="10B981"/>
</a:accent3>
<a:accent4>
<a:srgbClr val="F59E0B"/>
</a:accent4>
<a:accent5>
<a:srgbClr val="EF4444"/>
</a:accent5>
<a:accent6>
<a:srgbClr val="8B5CF6"/>
</a:accent6>
<a:hlink>
<a:srgbClr val="2563EB"/>
</a:hlink>
<a:folHlink>
<a:srgbClr val="7C3AED"/>
</a:folHlink>
</a:clrScheme>
<a:fontScheme name="AIRI">
<a:majorFont>
<a:latin typeface="Arial"/>
<a:ea typeface=""/>
<a:cs typeface="Arial"/>
</a:majorFont>
<a:minorFont>
<a:latin typeface="Arial"/>
<a:ea typeface=""/>
<a:cs typeface="Arial"/>
</a:minorFont>
</a:fontScheme>
<a:fmtScheme name="AIRI">
<a:fillStyleLst>
<a:solidFill>
<a:schemeClr val="phClr"/>
</a:solidFill>
<a:solidFill>
<a:schemeClr val="phClr"/>
</a:solidFill>
<a:solidFill>
<a:schemeClr val="phClr"/>
</a:solidFill>
</a:fillStyleLst>
<a:lnStyleLst>
<a:ln w="6350" cap="flat" cmpd="sng" algn="ctr">
<a:solidFill>
<a:schemeClr val="phClr"/>
</a:solidFill>
<a:prstDash val="solid"/>
</a:ln>
<a:ln w="12700" cap="flat" cmpd="sng" algn="ctr">
<a:solidFill>
<a:schemeClr val="phClr"/>
</a:solidFill>
<a:prstDash val="solid"/>
</a:ln>
<a:ln w="19050" cap="flat" cmpd="sng" algn="ctr">
<a:solidFill>
<a:schemeClr val="phClr"/>
</a:solidFill>
<a:prstDash val="solid"/>
</a:ln>
</a:lnStyleLst>
<a:effectStyleLst>
<a:effectStyle>
<a:effectLst/>
</a:effectStyle>
<a:effectStyle>
<a:effectLst/>
</a:effectStyle>
<a:effectStyle>
<a:effectLst/>
</a:effectStyle>
</a:effectStyleLst>
<a:bgFillStyleLst>
<a:solidFill>
<a:schemeClr val="phClr"/>
</a:solidFill>
<a:solidFill>
<a:schemeClr val="phClr"/>
</a:solidFill>
<a:solidFill>
<a:schemeClr val="phClr"/>
</a:solidFill>
</a:bgFillStyleLst>
</a:fmtScheme>
</a:themeElements>
<a:objectDefaults/>
<a:extraClrSchemeLst/>
</a:theme>"""
    private val SLIDE_MASTER_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
<p:cSld>
<p:bg>
<p:bgRef idx="1001">
<a:schemeClr val="bg1"/>
</p:bgRef>
</p:bg>
<p:spTree>
<p:nvGrpSpPr>
<p:cNvPr id="1" name=""/>
<p:cNvGrpSpPr/>
<p:nvPr/>
</p:nvGrpSpPr>
<p:grpSpPr>
<a:xfrm>
<a:off x="0" y="0"/>
<a:ext cx="0" cy="0"/>
<a:chOff x="0" y="0"/>
<a:chExt cx="0" cy="0"/>
</a:xfrm>
</p:grpSpPr>
<p:sp>
<p:nvSpPr>
<p:cNvPr id="2" name="Title Placeholder 1"/>
<p:cNvSpPr>
<a:spLocks noGrp="1"/>
</p:cNvSpPr>
<p:nvPr>
<p:ph type="title"/>
</p:nvPr>
</p:nvSpPr>
<p:spPr>
<a:xfrm>
<a:off x="609600" y="274638"/>
<a:ext cx="10972800" cy="1143000"/>
</a:xfrm>
<a:prstGeom prst="rect">
<a:avLst/>
</a:prstGeom>
</p:spPr>
<p:txBody>
<a:bodyPr vert="horz" lIns="91440" tIns="45720" rIns="91440" bIns="45720" rtlCol="0" anchor="ctr">
<a:normAutofit/>
</a:bodyPr>
<a:lstStyle/>
<a:p>
<a:r>
<a:rPr lang="en-US"/>
<a:t>Title</a:t>
</a:r>
</a:p>
</p:txBody>
</p:sp>
<p:sp>
<p:nvSpPr>
<p:cNvPr id="3" name="Text Placeholder 2"/>
<p:cNvSpPr>
<a:spLocks noGrp="1"/>
</p:cNvSpPr>
<p:nvPr>
<p:ph type="body" idx="1"/>
</p:nvPr>
</p:nvSpPr>
<p:spPr>
<a:xfrm>
<a:off x="609600" y="1600200"/>
<a:ext cx="10972800" cy="4525963"/>
</a:xfrm>
<a:prstGeom prst="rect">
<a:avLst/>
</a:prstGeom>
</p:spPr>
<p:txBody>
<a:bodyPr vert="horz" lIns="91440" tIns="45720" rIns="91440" bIns="45720" rtlCol="0">
<a:normAutofit/>
</a:bodyPr>
<a:lstStyle/>
<a:p>
<a:pPr lvl="0"/>
<a:r>
<a:rPr lang="en-US"/>
<a:t>Text</a:t>
</a:r>
</a:p>
</p:txBody>
</p:sp>
</p:spTree>
</p:cSld>
<p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>
<p:sldLayoutIdLst>
<p:sldLayoutId id="2147483649" r:id="rId1"/>
</p:sldLayoutIdLst>
<p:txStyles>
<p:titleStyle>
<a:lvl1pPr algn="l" defTabSz="914400" rtl="0" eaLnBrk="1" latinLnBrk="0" hangingPunct="1">
<a:spcBef>
<a:spcPct val="0"/>
</a:spcBef>
<a:buNone/>
<a:defRPr sz="4000" b="1" kern="1200">
<a:solidFill>
<a:schemeClr val="tx2"/>
</a:solidFill>
<a:latin typeface="+mj-lt"/>
<a:ea typeface="+mj-ea"/>
<a:cs typeface="+mj-cs"/>
</a:defRPr>
</a:lvl1pPr>
</p:titleStyle>
<p:bodyStyle>
<a:lvl1pPr marL="342900" indent="-342900" algn="l" defTabSz="914400" rtl="0" eaLnBrk="1" latinLnBrk="0" hangingPunct="1">
<a:spcBef>
<a:spcPct val="20000"/>
</a:spcBef>
<a:buFont typeface="Arial"/>
<a:buChar char="&#8226;"/>
<a:defRPr sz="2800" kern="1200">
<a:solidFill>
<a:schemeClr val="tx1"/>
</a:solidFill>
<a:latin typeface="+mn-lt"/>
<a:ea typeface="+mn-ea"/>
<a:cs typeface="+mn-cs"/>
</a:defRPr>
</a:lvl1pPr>
<a:lvl2pPr marL="742950" indent="-285750" algn="l" defTabSz="914400" rtl="0" eaLnBrk="1" latinLnBrk="0" hangingPunct="1">
<a:spcBef>
<a:spcPct val="20000"/>
</a:spcBef>
<a:buFont typeface="Arial"/>
<a:buChar char="&#8226;"/>
<a:defRPr sz="2400" kern="1200">
<a:solidFill>
<a:schemeClr val="tx1"/>
</a:solidFill>
<a:latin typeface="+mn-lt"/>
<a:ea typeface="+mn-ea"/>
<a:cs typeface="+mn-cs"/>
</a:defRPr>
</a:lvl2pPr>
<a:lvl3pPr marL="1143000" indent="-228600" algn="l" defTabSz="914400" rtl="0" eaLnBrk="1" latinLnBrk="0" hangingPunct="1">
<a:spcBef>
<a:spcPct val="20000"/>
</a:spcBef>
<a:buFont typeface="Arial"/>
<a:buChar char="&#8226;"/>
<a:defRPr sz="2000" kern="1200">
<a:solidFill>
<a:schemeClr val="tx1"/>
</a:solidFill>
<a:latin typeface="+mn-lt"/>
<a:ea typeface="+mn-ea"/>
<a:cs typeface="+mn-cs"/>
</a:defRPr>
</a:lvl3pPr>
</p:bodyStyle>
<p:otherStyle>
<a:defPPr>
<a:defRPr lang="en-US"/>
</a:defPPr>
<a:lvl1pPr marL="0" algn="l" defTabSz="914400" rtl="0" eaLnBrk="1" latinLnBrk="0" hangingPunct="1">
<a:defRPr sz="1800" kern="1200">
<a:solidFill>
<a:schemeClr val="tx1"/>
</a:solidFill>
<a:latin typeface="+mn-lt"/>
<a:ea typeface="+mn-ea"/>
<a:cs typeface="+mn-cs"/>
</a:defRPr>
</a:lvl1pPr>
</p:otherStyle>
</p:txStyles>
</p:sldMaster>"""
    private val SLIDE_LAYOUT_XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="obj" preserve="1">
<p:cSld name="Title and Content">
<p:spTree>
<p:nvGrpSpPr>
<p:cNvPr id="1" name=""/>
<p:cNvGrpSpPr/>
<p:nvPr/>
</p:nvGrpSpPr>
<p:grpSpPr>
<a:xfrm>
<a:off x="0" y="0"/>
<a:ext cx="0" cy="0"/>
<a:chOff x="0" y="0"/>
<a:chExt cx="0" cy="0"/>
</a:xfrm>
</p:grpSpPr>
<p:sp>
<p:nvSpPr>
<p:cNvPr id="2" name="Title 1"/>
<p:cNvSpPr>
<a:spLocks noGrp="1"/>
</p:cNvSpPr>
<p:nvPr>
<p:ph type="title"/>
</p:nvPr>
</p:nvSpPr>
<p:spPr/>
<p:txBody>
<a:bodyPr/>
<a:lstStyle/>
<a:p>
<a:r>
<a:rPr lang="en-US"/>
<a:t>Title</a:t>
</a:r>
</a:p>
</p:txBody>
</p:sp>
<p:sp>
<p:nvSpPr>
<p:cNvPr id="3" name="Content Placeholder 2"/>
<p:cNvSpPr>
<a:spLocks noGrp="1"/>
</p:cNvSpPr>
<p:nvPr>
<p:ph idx="1"/>
</p:nvPr>
</p:nvSpPr>
<p:spPr/>
<p:txBody>
<a:bodyPr/>
<a:lstStyle/>
<a:p>
<a:pPr lvl="0"/>
<a:r>
<a:rPr lang="en-US"/>
<a:t>Text</a:t>
</a:r>
</a:p>
</p:txBody>
</p:sp>
</p:spTree>
</p:cSld>
<p:clrMapOvr>
<a:masterClrMapping/>
</p:clrMapOvr>
</p:sldLayout>"""
}
