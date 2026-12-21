package com.airi.assistant.attachments

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.io.ByteArrayOutputStream

/**
 * Device PDF renderer built on [PdfDocument].
 *
 * [StaticLayout] performs Arabic shaping, bidirectional reordering and system
 * font fallback, and the PDF canvas embeds the glyphs it draws, so Arabic text
 * is readable instead of appearing as boxes or reversed letters. Content that
 * does not fit on one page flows onto further pages; more than
 * [PdfWriter.MAX_PAGES] pages is rejected rather than cut off.
 */
internal object AndroidPdfBackend : PdfBackend {
    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 48
    private const val BODY_SIZE = 11f
    private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
    private val HEADING_SIZES = floatArrayOf(20f, 16f, 14f, 12f, 12f, 12f)

    private class PageCursor(private val document: PdfDocument) {
        var page: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var number = 0
        var y = MARGIN.toFloat()

        fun startPage() {
            page?.let { document.finishPage(it) }
            number++
            require(number <= PdfWriter.MAX_PAGES) {
                "PDF content exceeds the ${PdfWriter.MAX_PAGES}-page limit; split it into several PDFs."
            }
            val started = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, number).create())
            page = started
            canvas = started.canvas
            y = MARGIN.toFloat()
        }

        fun ensureSpace(height: Float) {
            if (y > MARGIN && y + height > PAGE_HEIGHT - MARGIN) startPage()
        }

        fun finish() {
            page?.let { document.finishPage(it) }
            page = null
        }
    }

    override fun render(content: String): ByteArray {
        val document = PdfDocument()
        try {
            val cursor = PageCursor(document)
            cursor.startPage()
            val width = PAGE_WIDTH - 2 * MARGIN
            for (rawLine in content.split('\n')) {
                val line = rawLine.replace("\t", "    ").trimEnd()
                val heading = HEADING.matchEntire(line)
                val level = heading?.groupValues?.get(1)?.length
                val text = heading?.groupValues?.get(2) ?: line
                val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
                paint.color = Color.BLACK
                paint.textSize = if (level != null) HEADING_SIZES[level - 1] else BODY_SIZE
                paint.typeface = if (level != null) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                if (text.isEmpty()) {
                    val gap = paint.textSize * 1.1f
                    cursor.ensureSpace(gap)
                    cursor.y += gap
                    continue
                }
                val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                    .setLineSpacing(0f, 1.2f)
                    .setIncludePad(false)
                    .build()
                for (index in 0 until layout.lineCount) {
                    val top = layout.getLineTop(index)
                    val bottom = layout.getLineBottom(index)
                    val height = (bottom - top).toFloat()
                    cursor.ensureSpace(height)
                    val canvas = cursor.canvas ?: error("PDF page canvas is not available")
                    canvas.save()
                    canvas.translate(MARGIN.toFloat(), cursor.y - top)
                    canvas.clipRect(0f, top.toFloat(), width.toFloat(), bottom.toFloat())
                    layout.draw(canvas)
                    canvas.restore()
                    cursor.y += height
                }
                cursor.y += if (level != null) 4f else 2f
            }
            cursor.finish()
            return ByteArrayOutputStream().use { output ->
                document.writeTo(output)
                output.toByteArray()
            }
        } finally {
            document.close()
        }
    }
}
