package com.airi.assistant.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ChatAttachmentSupportTest {
    private fun ascii(s: String) = s.toByteArray(Charsets.US_ASCII)

    @Test fun detectsCommonFormats() {
        assertEquals("image/jpeg", ImageMimeSniffer.detect(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertEquals("image/png", ImageMimeSniffer.detect(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0)))
        assertEquals("image/gif", ImageMimeSniffer.detect(ascii("GIF89a....")))
    }

    @Test fun detectsWebpAndHeicWhichWereNeverRecognisedBefore() {
        assertEquals("image/webp", ImageMimeSniffer.detect(ascii("RIFF") + byteArrayOf(0, 0, 0, 0) + ascii("WEBP") + ascii("VP8 ")))
        assertEquals("image/heic", ImageMimeSniffer.detect(byteArrayOf(0, 0, 0, 24) + ascii("ftyp") + ascii("heic") + ByteArray(8)))
    }

    @Test fun shortOrUnknownInputNeverThrows() {
        assertNull(ImageMimeSniffer.detect(ByteArray(0)))
        assertNull(ImageMimeSniffer.detect(ByteArray(12)))
        assertNull(ImageMimeSniffer.detect(ascii("RIFF....WEBX")))
    }

    @Test fun boundedReaderEnforcesLimitAndReadsExactBytes() {
        val f = File.createTempFile("airi", ".bin").apply { writeBytes(ByteArray(10) { it.toByte() }) }
        try {
            assertNotNull(BoundedFileReader.read(f, 10))
            assertEquals(10, BoundedFileReader.read(f, 10)!!.size)
            assertNull(BoundedFileReader.read(f, 9))
        } finally { f.delete() }
        assertNull(BoundedFileReader.read(File("/nonexistent/airi"), 10))
    }
}
