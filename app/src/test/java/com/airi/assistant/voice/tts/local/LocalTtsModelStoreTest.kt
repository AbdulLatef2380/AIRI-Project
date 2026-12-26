package com.airi.assistant.voice.tts.local

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalTtsModelStoreTest {
    private val root: File = Files.createTempDirectory("tts").toFile()

    @AfterTest fun cleanUp() { root.deleteRecursively() }

    private val archive: ByteArray = ByteArrayOutputStream().also { bytes ->
        TarArchiveOutputStream(BZip2CompressorOutputStream(bytes)).use { tar ->
            for (name in listOf("pack/a.onnx", "../../escape.txt")) {
                val data = "data".toByteArray()
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = data.size.toLong() })
                tar.write(data)
                tar.closeArchiveEntry()
            }
        }
    }.toByteArray()

    private fun model(sha: String = sha256(archive)) =
        LocalTtsModel("m", "https://example.invalid/m.tar.bz2", sha, archive.size.toLong(), setOf("a.onnx"))

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Serves the archive, honouring Range like the real host. */
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val from = chain.request().header("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
        val builder = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .message("ok").code(if (from > 0) 206 else 200)
            .body(archive.copyOfRange(from, archive.size).toResponseBody())
        if (from > 0) builder.header("Content-Range", "bytes $from-${archive.size - 1}/${archive.size}")
        builder.build()
    }.build()

    @Test fun installsOnlyRequiredFilesAndDeletes() {
        val store = LocalTtsModelStore(root, model(), client)
        store.install(EmptyCoroutineContext)
        assertTrue(store.isInstalled())
        assertEquals(listOf("a.onnx"), store.modelDir.list()?.toList())
        assertFalse(File(root.parentFile, "escape.txt").exists())
        store.delete()
        assertFalse(store.isInstalled())
    }

    @Test fun resumesPartialDownload() {
        File(root, "m.part").writeBytes(archive.copyOfRange(0, 10))
        val store = LocalTtsModelStore(root, model(), client)
        store.install(EmptyCoroutineContext)
        assertTrue(store.isInstalled())
    }

    @Test fun rejectsWrongChecksum() {
        val store = LocalTtsModelStore(root, model(sha = "0".repeat(64)), client)
        assertFailsWith<IOException> { store.install(EmptyCoroutineContext) }
        assertFalse(store.isInstalled())
        assertFalse(File(root, "m.part").exists())
    }

    @Test fun wavHeaderMatchesPayload() {
        val wav = WavEncoder.encode(floatArrayOf(0f, 2f, -2f), 44_100)
        assertEquals(50, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
    }
}
