package com.airi.assistant.resources

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppCacheCleanerTest {
    private fun file(root: File, path: String, bytes: Int = 10) =
        File(root, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(bytes)) }

    @Test
    fun clearsTemporaryFilesAndKeepsProtectedOnes() {
        val root = Files.createTempDirectory("cache").toFile()
        val now = System.currentTimeMillis()
        val stale = file(root, "image_cache/a.bin", 30)
        val oldTemp = file(root, "airi_tts_old.audio").apply { setLastModified(now - 3_600_000) }
        val freshTemp = file(root, "airi_tts_new.audio")
        val attachment = file(root, "chat_attachments/photo.jpg")
        val projector = file(root, "mmproj_active.gguf")

        assertEquals(40L, AppCacheCleaner.clear(listOf(root), now))
        assertFalse(stale.exists())
        assertFalse(oldTemp.exists())
        assertTrue(freshTemp.exists())
        assertTrue(attachment.exists())
        assertTrue(projector.exists())
        root.deleteRecursively()
    }
}
