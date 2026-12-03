package com.airi.assistant.ui.viewmodel

import android.content.Context
import com.airi.assistant.domain.ChatAttachment
import java.io.File

/**
 * Attachment helpers extracted from ChatViewModel (audit 5.10: the class had grown past 7k lines).
 * Behaviour is unchanged except for the [ImageMimeSniffer] fix noted below.
 */

/** Detects an image type from its magic bytes. The bytes are authoritative, not the declared MIME. */
internal object ImageMimeSniffer {
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx")

    private fun ascii(bytes: ByteArray, offset: Int, length: Int): String =
        String(bytes, offset, length, Charsets.US_ASCII)

    fun detect(bytes: ByteArray): String? = when {
        bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> "image/jpeg"
        bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(PNG) -> "image/png"
        bytes.size >= 6 && ascii(bytes, 0, 6).let { it == "GIF87a" || it == "GIF89a" } -> "image/gif"
        // Fixed: the old code passed (offset, endIndex) to String(bytes, offset, length), so WebP/HEIC were
        // never recognised and files of 12..19 bytes threw StringIndexOutOfBounds.
        bytes.size >= 12 && ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WEBP" -> "image/webp"
        bytes.size >= 12 && ascii(bytes, 4, 4) == "ftyp" && ascii(bytes, 8, 4) in HEIF_BRANDS -> "image/heic"
        else -> null
    }
}

/** Reads a file only after a size check, then rejects growth/truncation during the read. */
internal object BoundedFileReader {
    fun read(file: File, maxBytes: Long): ByteArray? {
        val expectedLength = file.length()
        if (!file.isFile || expectedLength <= 0L || expectedLength > maxBytes || expectedLength > Int.MAX_VALUE) return null
        val bytes = ByteArray(expectedLength.toInt())
        return runCatching {
            java.io.FileInputStream(file).use { input ->
                var offset = 0
                while (offset < bytes.size) {
                    val count = input.read(bytes, offset, bytes.size - offset)
                    if (count <= 0) throw java.io.EOFException("Attachment changed while being read")
                    offset += count
                }
                if (input.read() != -1 || file.length() != expectedLength) {
                    throw java.io.IOException("Attachment changed while being read")
                }
            }
            bytes
        }.getOrNull()
    }
}

/** Persists/rebuilds attachment metadata for chat history and sent bubbles. */
internal class ChatAttachmentHistory(private val appContext: Context) {

    private companion object {
        const val SCHEMA_VERSION = 2
    }

    fun metadataJson(attachments: List<ChatAttachment>): String? {
        val entries = org.json.JSONArray()
        attachments.forEach { attachment ->
            val metadata = attachment.metadata
            val storedName = attachment.persistedPath
                ?.let(::File)
                ?.name
                ?.takeIf { it.isNotBlank() }
                ?: return@forEach
            entries.put(
                org.json.JSONObject()
                    .put("schema_version", SCHEMA_VERSION)
                    .put("id", metadata.id)
                    .put("uid", metadata.uid)
                    .put("file_name", storedName)
                    .put("kind", metadata.kind.name)
                    .put("display_name", metadata.safeDisplayName)
                    .put("mime_type", metadata.normalizedMimeType)
                    .put("size_bytes", metadata.sizeBytes ?: 0L)
            )
        }
        return entries.takeIf { it.length() > 0 }?.toString()
    }

    fun previewUri(metadata: String?): String? {
        if (metadata.isNullOrBlank()) return null
        val item = runCatching {
            val entries = org.json.JSONArray(metadata)
            (0 until entries.length())
                .asSequence()
                .map { entries.optJSONObject(it) }
                .firstOrNull { entry ->
                    entry != null && (entry.optString("kind") == "IMAGE" || entry.optString("kind") == "CAMERA")
                }
        }.getOrNull() ?: return null
        val storedName = item.optString("file_name")
        if (storedName.isBlank() || storedName != File(storedName).name) return null
        val file = File(File(appContext.filesDir, "attachments"), storedName)
        if (!file.isFile || java.nio.file.Files.isSymbolicLink(file.toPath())) return null
        return runCatching {
            androidx.core.content.FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                file
            ).toString()
        }.getOrNull()
    }

    /** Rebuilds safe, openable attachment descriptors for history and sent bubbles. */
    fun previews(metadata: String?): List<ChatAttachment> {
        if (metadata.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = File(appContext.filesDir, "attachments").canonicalFile
            val entries = org.json.JSONArray(metadata)
            buildList {
                for (index in 0 until entries.length()) {
                    val entry = entries.optJSONObject(index) ?: continue
                    val storedName = entry.optString("file_name")
                    if (storedName.isBlank() || storedName != File(storedName).name) continue
                    val file = File(root, storedName).canonicalFile
                    if (file.parentFile != root || !file.isFile || java.nio.file.Files.isSymbolicLink(file.toPath())) continue
                    val kind = runCatching {
                        ChatAttachment.Kind.valueOf(entry.optString("kind"))
                    }.getOrDefault(ChatAttachment.Kind.FILE)
                    val uri = runCatching {
                        androidx.core.content.FileProvider.getUriForFile(
                            appContext,
                            "${appContext.packageName}.fileprovider",
                            file,
                        )
                    }.getOrNull()
                    add(ChatAttachment(
                        id = entry.optString("id").ifBlank { "history-${file.name}" },
                        kind = kind,
                        uri = uri,
                        displayName = entry.optString("display_name").ifBlank { file.name },
                        mimeType = entry.optString("mime_type").ifBlank { null },
                        sizeBytes = entry.optLong("size_bytes", file.length()),
                        persistedPath = file.absolutePath,
                        uid = entry.optString("uid").ifBlank { "history-${file.name}" },
                    ))
                }
            }
        }.getOrDefault(emptyList())
    }
}
