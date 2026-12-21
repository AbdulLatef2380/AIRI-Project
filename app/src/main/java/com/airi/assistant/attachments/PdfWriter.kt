package com.airi.assistant.attachments

import java.io.ByteArrayOutputStream
import java.util.Locale

/** Renders normalized plain text into PDF bytes. A backend must reject content it cannot draw; it must never drop it. */
internal interface PdfBackend {
    fun render(content: String): ByteArray
}

/**
 * PDF entry point used by [DocumentGenerator].
 *
 * On a device the Android renderer is used: it shapes and reorders Arabic/Hebrew
 * text, falls back across system fonts and embeds the glyphs it uses. The
 * portable renderer exists for plain-JVM runs; it supports Latin (WinAnsi) text
 * only and refuses everything else with an explicit error instead of writing
 * boxes or reversed letters.
 *
 * Neither backend truncates: content that needs more than [MAX_PAGES] pages is
 * rejected so a "successful" PDF always contains everything that was requested.
 */
object PdfWriter {
    const val MAX_PAGES = 500
    const val MAX_CONTENT_CHARS = 1_000_000

    /** Test hook: forces a backend regardless of the runtime. */
    @Volatile
    internal var backendOverride: PdfBackend? = null

    fun render(content: String): ByteArray {
        require(content.isNotBlank()) { "PDF content must not be blank" }
        require(content.length <= MAX_CONTENT_CHARS) { "PDF content is too large (limit $MAX_CONTENT_CHARS characters)" }
        val normalized = normalize(content)
        backendOverride?.let { return it.render(normalized) }
        if (androidRuntimeAvailable()) {
            try {
                return AndroidPdfBackend.render(normalized)
            } catch (error: IllegalArgumentException) {
                throw error
            } catch (error: Exception) {
                // The device renderer failed for a reason unrelated to the content;
                // the portable renderer still writes Latin text and rejects the rest.
            }
        }
        return PortablePdfBackend.render(normalized)
    }

    private fun androidRuntimeAvailable(): Boolean = try {
        android.os.Build.VERSION.SDK_INT >= 26
    } catch (error: Throwable) {
        false
    }

    private fun normalize(value: String): String {
        val unified = value.replace("\r\n", "\n").replace('\r', '\n')
        return buildString(unified.length) {
            for (c in unified) if (c == '\n' || c == '\t' || !Character.isISOControl(c)) append(c)
        }
    }
}

/** Pure-JVM PDF 1.4 writer: A4 pages, standard Helvetica, WinAnsi text, measured word wrapping. */
internal object PortablePdfBackend : PdfBackend {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 56
    private const val BODY_SIZE = 11
    private const val HEX_DIGITS = "0123456789ABCDEF"
    private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
    private val HEADING_SIZES = intArrayOf(20, 16, 14, 12, 12, 12)

    private class Placed(val bytes: ByteArray, val bold: Boolean, val size: Int, val baseline: Int)

    override fun render(content: String): ByteArray {
        val pages = layout(content)
        val pageCount = pages.size
        val objectCount = 4 + 2 * pageCount
        val out = ByteArrayOutputStream()
        fun put(value: String) = out.write(value.toByteArray(Charsets.ISO_8859_1))
        val offsets = IntArray(objectCount)

        put("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n")
        fun obj(number: Int, body: String) {
            offsets[number - 1] = out.size()
            put("$number 0 obj\n$body\nendobj\n")
        }
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        val kids = (0 until pageCount).joinToString(" ") { "${5 + 2 * it} 0 R" }
        obj(2, "<< /Type /Pages /Kids [$kids] /Count $pageCount >>")
        obj(3, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        obj(4, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>")
        pages.forEachIndexed { index, placed ->
            val pageNumber = 5 + 2 * index
            val contentNumber = pageNumber + 1
            obj(
                pageNumber,
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $PAGE_WIDTH $PAGE_HEIGHT] " +
                    "/Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents $contentNumber 0 R >>",
            )
            val stream = contentStream(placed).toByteArray(Charsets.ISO_8859_1)
            offsets[contentNumber - 1] = out.size()
            put("$contentNumber 0 obj\n<< /Length ${stream.size} >>\nstream\n")
            out.write(stream)
            put("endstream\nendobj\n")
        }
        val xrefOffset = out.size()
        put("xref\n0 ${objectCount + 1}\n0000000000 65535 f \n")
        offsets.forEach { put(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
        put("trailer\n<< /Size ${objectCount + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
        return out.toByteArray()
    }

    private fun contentStream(lines: List<Placed>): String = buildString {
        for (line in lines) {
            append("BT /").append(if (line.bold) "F2" else "F1").append(' ').append(line.size)
                .append(" Tf ").append(MARGIN).append(' ').append(line.baseline).append(" Td <")
            for (b in line.bytes) {
                val v = b.toInt() and 0xFF
                append(HEX_DIGITS[v shr 4]).append(HEX_DIGITS[v and 0xF])
            }
            append("> Tj ET\n")
        }
    }

    private fun layout(content: String): List<List<Placed>> {
        val maxWidth = (PAGE_WIDTH - 2 * MARGIN).toDouble()
        val pages = ArrayList<ArrayList<Placed>>()
        pages.add(ArrayList())
        var cursor = MARGIN
        for (rawLine in content.split('\n')) {
            val line = rawLine.replace("\t", "    ").trimEnd()
            val heading = HEADING.matchEntire(line)
            val level = heading?.groupValues?.get(1)?.length
            val text = heading?.groupValues?.get(2) ?: line
            val bold = level != null
            val size = if (level != null) HEADING_SIZES[level - 1] else BODY_SIZE
            val advance = when {
                level != null -> size + 6
                text.isEmpty() -> 10
                else -> 15
            }
            for (piece in wrap(text, bold, size, maxWidth)) {
                if (cursor > MARGIN && cursor + advance > PAGE_HEIGHT - MARGIN) {
                    require(pages.size < PdfWriter.MAX_PAGES) {
                        "PDF content exceeds the ${PdfWriter.MAX_PAGES}-page limit; split it into several PDFs."
                    }
                    pages.add(ArrayList())
                    cursor = MARGIN
                }
                if (piece.isNotEmpty()) pages.last().add(Placed(encodeLine(piece), bold, size, PAGE_HEIGHT - cursor - size))
                cursor += advance
            }
        }
        return pages
    }

    /** Greedy word wrap using the real Helvetica advance widths; leading spaces are kept on the first line. */
    private fun wrap(text: String, bold: Boolean, size: Int, maxWidth: Double): List<String> {
        if (text.isEmpty()) return listOf("")
        val indent = text.takeWhile { it == ' ' }
        val lines = ArrayList<String>()
        var current = indent
        var first = true
        for (word in text.substring(indent.length).split(' ')) {
            val candidate = if (first || current.isEmpty()) current + word else "$current $word"
            first = false
            if (width(candidate, bold, size) <= maxWidth) {
                current = candidate
                continue
            }
            if (current.isNotBlank()) {
                lines.add(current)
                current = ""
            }
            if (width(word, bold, size) <= maxWidth) {
                current = word
                continue
            }
            var piece = StringBuilder()
            for (ch in word) {
                if (piece.isNotEmpty() && width(piece.toString() + ch, bold, size) > maxWidth) {
                    lines.add(piece.toString())
                    piece = StringBuilder()
                }
                piece.append(ch)
            }
            current = piece.toString()
        }
        lines.add(current)
        return lines
    }

    private fun width(text: String, bold: Boolean, size: Int): Double {
        val table = if (bold) BOLD_WIDTHS else REGULAR_WIDTHS
        var total = 0
        for (ch in text) total += table[encode(ch) - 32]
        return total * size / 1000.0
    }

    private fun encodeLine(text: String): ByteArray = ByteArray(text.length) { encode(text[it]).toByte() }

    private fun encode(ch: Char): Int {
        val code = ch.code
        val byte = when {
            code in 0x20..0x7E -> code
            code in 0xA0..0xFF -> code
            else -> EXTRA_WIN_ANSI[code] ?: -1
        }
        require(byte >= 0) {
            "This PDF renderer supports Latin (WinAnsi) text only, but the content contains U+" +
                String.format(Locale.ROOT, "%04X", code) +
                ". Arabic and other scripts are rendered by the Android PDF backend; the content was not truncated or replaced."
        }
        return byte
    }

    // Windows-1252 code points that are not in Latin-1 (0x80..0x9F range).
    private val EXTRA_WIN_ANSI = mapOf(
        0x0152 to 0x8C, 0x0153 to 0x9C, 0x0160 to 0x8A, 0x0161 to 0x9A,
        0x0178 to 0x9F, 0x017D to 0x8E, 0x017E to 0x9E, 0x0192 to 0x83,
        0x02C6 to 0x88, 0x02DC to 0x98, 0x2013 to 0x96, 0x2014 to 0x97,
        0x2018 to 0x91, 0x2019 to 0x92, 0x201A to 0x82, 0x201C to 0x93,
        0x201D to 0x94, 0x201E to 0x84, 0x2020 to 0x86, 0x2021 to 0x87,
        0x2022 to 0x95, 0x2026 to 0x85, 0x2030 to 0x89, 0x2039 to 0x8B,
        0x203A to 0x9B, 0x20AC to 0x80, 0x2122 to 0x99,
    )

    // Helvetica advance widths (1/1000 em) for bytes 32..255; 0 marks bytes WinAnsi leaves undefined.
    private val REGULAR_WIDTHS = intArrayOf(
        278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
        1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778,
        667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
        333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556,
        556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584, 0,
        556, 0, 222, 556, 333, 1000, 556, 556, 333, 1000, 667, 333, 1000, 0, 611, 0,
        0, 222, 222, 333, 333, 350, 556, 1000, 333, 1000, 500, 333, 944, 0, 500, 667,
        278, 333, 556, 556, 556, 556, 260, 556, 333, 737, 370, 556, 584, 333, 737, 333,
        400, 584, 333, 333, 333, 556, 537, 278, 333, 333, 365, 556, 834, 834, 834, 611,
        667, 667, 667, 667, 667, 667, 1000, 722, 667, 667, 667, 667, 278, 278, 278, 278,
        722, 722, 778, 778, 778, 778, 778, 584, 778, 722, 722, 722, 722, 667, 667, 611,
        556, 556, 556, 556, 556, 556, 889, 500, 556, 556, 556, 556, 278, 278, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 584, 611, 556, 556, 556, 556, 500, 556, 500,
    )

    // Helvetica-Bold advance widths for bytes 32..255.
    private val BOLD_WIDTHS = intArrayOf(
        278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611,
        975, 722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778,
        667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 333, 278, 333, 584, 556,
        333, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611,
        611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584, 0,
        556, 0, 278, 556, 500, 1000, 556, 556, 333, 1000, 667, 333, 1000, 0, 611, 0,
        0, 278, 278, 500, 500, 350, 556, 1000, 333, 1000, 556, 333, 944, 0, 500, 667,
        278, 333, 556, 556, 556, 556, 280, 556, 333, 737, 370, 556, 584, 333, 737, 333,
        400, 584, 333, 333, 333, 611, 556, 278, 333, 333, 365, 556, 834, 834, 834, 611,
        722, 722, 722, 722, 722, 722, 1000, 722, 667, 667, 667, 667, 278, 278, 278, 278,
        722, 722, 778, 778, 778, 778, 778, 584, 778, 722, 722, 722, 722, 667, 667, 611,
        556, 556, 556, 556, 556, 556, 889, 556, 556, 556, 556, 556, 278, 278, 278, 278,
        611, 611, 611, 611, 611, 611, 611, 584, 611, 611, 611, 611, 611, 556, 611, 556,
    )
}
