package com.airi.assistant.attachments

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Minimal dependency-free PPTX writer for text slides. */
object PptxGenerator {
    data class Generated(val fileName: String, val mimeType: String, val bytes: ByteArray, val slideCount: Int)

    private const val MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    private const val MAIN_CT = "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"
    private const val SLIDE_CT = "application/vnd.openxmlformats-officedocument.presentationml.slide+xml"
    private const val MASTER_CT = "application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"
    private const val LAYOUT_CT = "application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"
    private const val PML = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private const val DML = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    fun generate(fileName: String, content: String): Generated {
        val safeName = fileName.trim().substringAfterLast('/').substringAfterLast('\\')
        require(safeName.isNotBlank()) { "A file name is required" }
        val slides = content.split(Regex("(?m)^\\s*---+\\s*$"))
            .filter { it.isNotBlank() }
            .take(100)
        require(slides.isNotEmpty()) { "Presentation must contain at least one slide" }
        val bytes = zipBytes { zip ->
            entry(zip, "[Content_Types].xml", contentTypes(slides.size))
            entry(zip, "_rels/.rels", packageRelationships())
            entry(zip, "docProps/core.xml", coreProperties(safeName))
            entry(zip, "ppt/presentation.xml", presentation(slides.size))
            entry(zip, "ppt/_rels/presentation.xml.rels", presentationRelationships(slides.size))
            entry(zip, "ppt/slideMasters/slideMaster1.xml", slideMaster())
            entry(zip, "ppt/slideMasters/_rels/slideMaster1.xml.rels", slideMasterRelationships())
            entry(zip, "ppt/slideLayouts/slideLayout1.xml", slideLayout())
            entry(zip, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", slideLayoutRelationships())
            entry(zip, "ppt/theme/theme1.xml", theme())
            entry(zip, "ppt/presProps.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><p:presentationPr xmlns:p=\"$PML\"/>")
            entry(zip, "ppt/viewProps.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><p:viewPr xmlns:p=\"$PML\"/>")
            entry(zip, "ppt/tableStyles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><a:tblStyleLst xmlns:a=\"$DML\"/>")
            slides.forEachIndexed { index, text ->
                val number = index + 1
                entry(zip, "ppt/slides/slide$number.xml", slide(text, number))
                entry(zip, "ppt/slides/_rels/slide$number.xml.rels", slideRelationships())
            }
        }
        return Generated(safeName, MIME, bytes, slides.size)
    }

    private fun contentTypes(count: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        append("<Override PartName=\"/ppt/presentation.xml\" ContentType=\"$MAIN_CT\"/><Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"$MASTER_CT\"/><Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"$LAYOUT_CT\"/><Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/><Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>")
        repeat(count) { append("<Override PartName=\"/ppt/slides/slide${it + 1}.xml\" ContentType=\"$SLIDE_CT\"/>") }
        append("</Types>")
    }

    private fun packageRelationships() = relationships("http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument", "ppt/presentation.xml", "rId1")

    private fun presentation(count: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><p:presentation xmlns:a=\"$DML\" xmlns:r=\"$REL\" xmlns:p=\"$PML\" saveSubsetFonts=\"1\"><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:sldIdLst>")
        repeat(count) { append("<p:sldId id=\"${256 + it}\" r:id=\"rId${it + 2}\"/>") }
        append("</p:sldIdLst><p:sldSz cx=\"12192000\" cy=\"6858000\" type=\"screen16x9\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>")
    }

    private fun presentationRelationships(count: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
        append("<Relationship Id=\"rId1\" Type=\"$REL/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>")
        repeat(count) { append("<Relationship Id=\"rId${it + 2}\" Type=\"$REL/slide\" Target=\"slides/slide${it + 1}.xml\"/>") }
        append("</Relationships>")
    }

    private fun slide(text: String, number: Int): String {
        val lines = text.trim().lineSequence().toList()
        val title = lines.firstOrNull().orEmpty().take(240)
        val body = lines.drop(1).joinToString("\n").take(8_000)
        return """<?xml version="1.0" encoding="UTF-8"?><p:sld xmlns:a="$DML" xmlns:r="$REL" xmlns:p="$PML"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/><p:sp><p:nvSpPr><p:cNvPr id="2" name="Title $number"/><p:cNvSpPr/><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr lang="en-US"/><a:t>${xml(title)}</a:t></a:r><a:endParaRPr lang="en-US"/></a:p></p:txBody></p:sp><p:sp><p:nvSpPr><p:cNvPr id="3" name="Body $number"/><p:cNvSpPr/><p:nvPr><p:ph type="body" idx="1"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:lstStyle/>${body.lineSequence().joinToString("") { "<a:p><a:r><a:rPr lang=\"en-US\"/><a:t>${xml(it)}</a:t></a:r></a:p>" }}</p:txBody></p:sp></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"""
    }

    private fun slideMaster() = """<?xml version="1.0" encoding="UTF-8"?><p:sldMaster xmlns:a="$DML" xmlns:r="$REL" xmlns:p="$PML"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld><p:sldLayoutIdLst><p:sldLayoutId id="1" r:id="rId1"/></p:sldLayoutIdLst><p:txStyles/><p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/></p:sldMaster>"""
    private fun slideLayout() = """<?xml version="1.0" encoding="UTF-8"?><p:sldLayout xmlns:a="$DML" xmlns:r="$REL" xmlns:p="$PML" type="titleAndContent"><p:cSld name="Title and Content"><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"""
    private fun slideMasterRelationships() = relationships("$REL/slideLayout", "../slideLayouts/slideLayout1.xml", "rId1")
    private fun slideLayoutRelationships() = relationships("$REL/slideMaster", "../slideMasters/slideMaster1.xml", "rId1")
    private fun slideRelationships() = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"$REL/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/></Relationships>"
    private fun relationships(type: String, target: String, id: String) = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"$id\" Type=\"$type\" Target=\"$target\"/></Relationships>"
    private fun theme() = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><a:theme xmlns:a=\"$DML\" name=\"AIRI\"><a:themeElements><a:clrScheme name=\"AIRI\"><a:dk1><a:sysClr val=\"windowText\" lastClr=\"000000\"/></a:dk1><a:lt1><a:sysClr val=\"window\" lastClr=\"FFFFFF\"/></a:lt1><a:dk2><a:srgbClr val=\"1F2937\"/></a:dk2><a:lt2><a:srgbClr val=\"F9FAFB\"/></a:lt2><a:accent1><a:srgbClr val=\"4F46E5\"/></a:accent1></a:clrScheme><a:fontScheme name=\"AIRI\"><a:majorFont><a:latin typeface=\"Arial\"/></a:majorFont><a:minorFont><a:latin typeface=\"Arial\"/></a:minorFont></a:fontScheme><a:fmtScheme name=\"AIRI\"><a:fillStyleLst/><a:lnStyleLst/><a:effectStyleLst/><a:bgFillStyleLst/></a:fmtScheme></a:themeElements></a:theme>"
    private fun coreProperties(fileName: String) = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\"><dc:title xmlns:dc=\"http://purl.org/dc/elements/1.1/\">${xml(fileName)}</dc:title></cp:coreProperties>"
    private fun xml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
    private fun zipBytes(write: (ZipOutputStream) -> Unit): ByteArray = ByteArrayOutputStream().use { output -> ZipOutputStream(output).use(write); output.toByteArray() }
    private fun entry(zip: ZipOutputStream, name: String, content: String) { zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray(StandardCharsets.UTF_8)); zip.closeEntry() }
}
