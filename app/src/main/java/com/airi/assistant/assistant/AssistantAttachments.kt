package com.airi.assistant.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Base64
import com.airi.assistant.attachments.AttachmentContentExtractor
import com.airi.assistant.execution.ExecutionRequest
import java.io.ByteArrayOutputStream
import java.io.File

internal class AssistantAttachment(val name: String, val image: ExecutionRequest.ImagePart?, val text: String)

/** Carries picked files from [AssistantPickActivity] to the bar. Memory only; used on the main thread. */
internal object AssistantAttachments {
    private const val MAX_ITEMS = 4
    private const val MAX_BYTES = 15L * 1024 * 1024
    private const val MAX_SIDE = 1600
    private const val MAX_CHARS = 12_000

    val items = mutableListOf<AssistantAttachment>()
    var picking = false
    var onResult: ((failed: Boolean) -> Unit)? = null

    fun deliver(item: AssistantAttachment?, failed: Boolean) {
        picking = false
        if (item != null) {
            if (items.size >= MAX_ITEMS) items.removeAt(0)
            items.add(item)
        }
        onResult?.invoke(failed)
    }

    /** Call off the main thread. Throws when the file is too large or cannot be read. */
    fun load(context: Context, uri: Uri): AssistantAttachment {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment.orEmpty()
        val mime = resolver.getType(uri).orEmpty()
        val copy = File.createTempFile("bar", null, context.cacheDir)
        try {
            requireNotNull(resolver.openInputStream(uri)).use { input ->
                copy.outputStream().use { out ->
                    val buffer = ByteArray(8_192)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_BYTES)
                        out.write(buffer, 0, count)
                    }
                }
            }
            if (mime.startsWith("image/")) return AssistantAttachment(name, image(copy), "")
            require(AttachmentContentExtractor.supports(mime, name))
            val text = AttachmentContentExtractor.extract(copy, mime, name, MAX_CHARS)
            require(text.isNotBlank())
            return AssistantAttachment(name, null, text)
        } finally {
            copy.delete()
        }
    }

    private fun image(file: File): ExecutionRequest.ImagePart {
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder also applies the camera's rotation.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = maxOf(info.size.width, info.size.height)
                if (side > MAX_SIDE) {
                    decoder.setTargetSize(info.size.width * MAX_SIDE / side, info.size.height * MAX_SIDE / side)
                }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2
            requireNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }))
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bitmap.recycle()
        return ExecutionRequest.ImagePart("image/jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }
}
