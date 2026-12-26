package com.airi.assistant.computer.vision

import android.content.Context
import android.graphics.Bitmap
import com.airi.assistant.computer.contracts.ScreenElement
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
import java.io.File

/** On-device Arabic OCR using the bundled Tesseract model. */
object ArabicOcr {
    /** Plain text for callers that need no positions. "" when unavailable. */
    fun recognizeText(context: Context, bitmap: Bitmap): String =
        withTesseract(context, bitmap) { it.getUTF8Text().orEmpty().trim() }.orEmpty()

    /** One element per recognised line, with its position. Null when recognition could not run. */
    fun recognize(context: Context, bitmap: Bitmap): List<ScreenElement>? =
        withTesseract(context, bitmap) { tess ->
            tess.getUTF8Text() // runs recognition; the iterator is empty without it
            val iterator = tess.resultIterator ?: return@withTesseract null
            val lines = mutableListOf<ScreenElement>()
            try {
                iterator.begin()
                do {
                    val text = iterator.getUTF8Text(RIL_TEXTLINE)?.trim().orEmpty()
                    if (text.isEmpty()) continue
                    val box = iterator.getBoundingRect(RIL_TEXTLINE)
                    lines += ScreenElement(0, text, box.left, box.top, box.right, box.bottom)
                } while (iterator.next(RIL_TEXTLINE))
            } finally {
                iterator.delete()
            }
            lines
        }

    @Synchronized
    private fun <T> withTesseract(context: Context, bitmap: Bitmap, read: (TessBaseAPI) -> T?): T? = runCatching {
        val dataRoot = File(context.filesDir, "tesseract").apply { mkdirs() }
        val tessData = File(dataRoot, "tessdata").apply { mkdirs() }
        val model = File(tessData, "ara.traineddata")
        if (!model.exists() || model.length() < 100_000L) {
            context.assets.open("tessdata/ara.traineddata").use { input ->
                model.outputStream().use { output -> input.copyTo(output) }
            }
        }
        val tess = TessBaseAPI()
        try {
            if (!tess.init(dataRoot.absolutePath, "ara")) return@runCatching null
            tess.setImage(bitmap)
            read(tess)
        } finally {
            tess.recycle()
        }
    }.getOrNull()
}
