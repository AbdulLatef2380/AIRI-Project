package com.airi.assistant.attachments

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentReferenceTest {
    private val filesDir: File = Files.createTempDirectory("airi-ref").toFile()
    private val staged = File(filesDir, "attachments").apply { mkdirs() }
        .resolve("123e4567-e89b-12d3-a456-426614174000_clip.mp4").apply { writeText("x") }

    @Test
    fun aStagedFileRoundTripsThroughItsReference() {
        val reference = AttachmentReference.forPath(staged.absolutePath)!!
        assertEquals(staged.canonicalFile, AttachmentReference.resolve(reference, filesDir))
        assertEquals("clip.mp4", AttachmentReference.originalName(staged))
    }

    @Test
    fun referencesCannotLeaveTheAttachmentDirectory() {
        File(filesDir, "secret.db").writeText("secret")
        Files.createSymbolicLink(File(staged.parentFile, "link").toPath(), File(filesDir, "secret.db").toPath())
        listOf("../secret.db", "..", "link", "missing.mp4", "a/b", ".hidden.part").forEach { name ->
            assertTrue(name, runCatching { AttachmentReference.resolve(AttachmentReference.SCHEME + name, filesDir) }.isFailure)
        }
        assertTrue(runCatching { AttachmentReference.resolve("file:///etc/passwd", filesDir) }.isFailure)
    }
}
