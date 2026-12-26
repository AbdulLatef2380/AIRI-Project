package com.airi.assistant.voice.tts.local

import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.CoroutineContext

/**
 * Download (resumable), verify, extract and delete one model under [root].
 * Blocking; call off the main thread. Plain JVM so it is unit-testable.
 */
class LocalTtsModelStore(
    private val root: File,
    private val model: LocalTtsModel,
    private val client: OkHttpClient = OkHttpClient()
) {
    val modelDir: File get() = File(root, model.id)
    private val partFile get() = File(root, "${model.id}.part")
    private val stagingDir get() = File(root, "${model.id}.staging")

    fun isInstalled(): Boolean =
        model.requiredFiles.all { File(modelDir, it).let { f -> f.isFile && f.length() > 0 } }

    fun install(context: CoroutineContext, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        if (isInstalled()) return
        if (!root.isDirectory && !root.mkdirs()) throw IOException("storage_unavailable")
        download(context, onProgress)
        if (partFile.length() != model.sizeBytes || sha256(partFile, context) != model.sha256) {
            partFile.delete()
            throw IOException("checksum_mismatch")
        }
        extract(context)
    }

    fun delete() {
        modelDir.deleteRecursively()
        stagingDir.deleteRecursively()
        partFile.delete()
    }

    private fun download(context: CoroutineContext, onProgress: (Long, Long) -> Unit) {
        if (partFile.length() > model.sizeBytes) partFile.delete()
        val have = partFile.length()
        if (have == model.sizeBytes) return
        // The archive plus its extracted files need roughly three times its size.
        if (root.usableSpace in 1 until model.sizeBytes * 3 - have) throw IOException("not_enough_space")
        val request = Request.Builder().url(model.url)
        if (have > 0) request.header("Range", "bytes=$have-")
        client.newCall(request.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("http_${response.code}")
            val append = response.code == 206 &&
                response.header("Content-Range")?.startsWith("bytes $have-") == true
            if (response.code == 206 && !append) throw IOException("bad_range")
            val body = response.body ?: throw IOException("empty_body")
            var written = if (append) have else 0L
            FileOutputStream(partFile, append).use { out ->
                val input = body.byteStream()
                val buffer = ByteArray(BUFFER)
                while (true) {
                    context.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    written += n
                    if (written > model.sizeBytes) break
                    out.write(buffer, 0, n)
                    onProgress(written, model.sizeBytes)
                }
            }
            if (written > model.sizeBytes) {
                partFile.delete()
                throw IOException("checksum_mismatch")
            }
            // A short read keeps the partial file so the next attempt resumes.
            if (written < model.sizeBytes) throw IOException("incomplete_download")
        }
    }

    private fun extract(context: CoroutineContext) {
        stagingDir.deleteRecursively()
        if (!stagingDir.mkdirs()) throw IOException("storage_unavailable")
        try {
            TarArchiveInputStream(BZip2CompressorInputStream(partFile.inputStream().buffered())).use { tar ->
                while (true) {
                    context.ensureActive()
                    val entry = tar.nextEntry ?: break
                    // Only known base names are written, so archive paths cannot escape.
                    val name = entry.name.substringAfterLast('/')
                    if (!entry.isFile || (name !in model.requiredFiles && name != "LICENSE")) continue
                    File(stagingDir, name).outputStream().use { tar.copyTo(it, BUFFER) }
                }
            }
            if (!model.requiredFiles.all { File(stagingDir, it).isFile }) throw IOException("archive_incomplete")
            modelDir.deleteRecursively()
            if (!stagingDir.renameTo(modelDir)) throw IOException("storage_unavailable")
            partFile.delete()
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private fun sha256(file: File, context: CoroutineContext): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                context.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}
