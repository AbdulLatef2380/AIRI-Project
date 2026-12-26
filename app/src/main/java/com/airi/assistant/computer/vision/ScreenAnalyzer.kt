package com.airi.assistant.computer.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.airi.assistant.computer.contracts.ComputerObservation
import com.airi.assistant.computer.contracts.ScreenElement
import com.airi.assistant.computer.policy.ScreenSanitizer
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Turns a frame into a sanitised observation entirely on device: ML Kit for Latin lines (with
 * positions) and Tesseract for Arabic lines. Both report line positions
 * so sensitive lines can be masked.
 */
class ScreenAnalyzer(private val context: Context) {

    /** [preview] is null when the frame could not be fully masked, so it must not be shown. */
    data class Analysis(val observation: ComputerObservation, val preview: Bitmap?)

    /** [frame] must be mutable: redacted lines are painted over before it is previewed. */
    suspend fun analyze(frame: Bitmap): Analysis = withContext(Dispatchers.Default) {
        val latinResult = latinLines(frame)
        val arabicResult = ArabicOcr.recognize(context, frame)
        val latin = latinResult.orEmpty().filter { line -> line.text.none { it.isArabic() } }
        // Lines of Arabic-Indic digits are kept too: a code often sits on its own line.
        val arabic = arabicResult.orEmpty().filter { line ->
            line.text.count { it.isArabic() } >= 2 || line.text.count { it in '\u0660'..'\u0669' } >= 3
        }
        val numbered = (latin + arabic).mapIndexed { index, element -> element.copy(id = index + 1) }
        val sanitized = ScreenSanitizer.sanitize(numbered)

        val canvas = Canvas(frame)
        val mask = Paint().apply { color = Color.BLACK }
        sanitized.redacted.filter { it.hasBounds }.forEach {
            canvas.drawRect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat(), mask)
        }
        val maskable = latinResult != null && arabicResult != null && sanitized.redacted.all { it.hasBounds }
        Analysis(
            observation = ComputerObservation(
                id = UUID.randomUUID().toString(),
                capturedAtMs = System.currentTimeMillis(),
                width = frame.width,
                height = frame.height,
                elements = sanitized.elements,
                redactedCount = sanitized.redacted.size,
            ),
            preview = frame.takeIf { maskable },
        )
    }

    private suspend fun latinLines(bitmap: Bitmap): List<ScreenElement>? =
        suspendCancellableCoroutine { continuation ->
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    recognizer.close()
                    val lines = result.textBlocks.flatMap { it.lines }.map { line ->
                        val box = line.boundingBox
                        ScreenElement(
                            id = 0,
                            text = line.text,
                            left = box?.left ?: 0,
                            top = box?.top ?: 0,
                            right = box?.right ?: 0,
                            bottom = box?.bottom ?: 0,
                        )
                    }
                    if (continuation.isActive) continuation.resume(lines)
                }
                .addOnFailureListener {
                    recognizer.close()
                    if (continuation.isActive) continuation.resume(null)
                }
        }

    private fun Char.isArabic(): Boolean = this in '\u0621'..'\u064A'
}
