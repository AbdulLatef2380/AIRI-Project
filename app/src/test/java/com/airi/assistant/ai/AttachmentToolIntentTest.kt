package com.airi.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentToolIntentTest {
    private fun message(request: String, name: String, type: String) =
        "$request\n\n[Attachment metadata: name=\"$name\"; type=\"$type\"; size=2 MB; uri=\"airi-attachment://x\"]"

    @Test
    fun theVerbIsEnoughWhenTheFileIsAttached() {
        assertEquals(setOf("process_video"), ArtifactOperationIntent.requestedTools(message("قص أول 10 ثواني", "a.mp4", "video/mp4")))
        assertEquals(setOf("process_audio"), ArtifactOperationIntent.requestedTools(message("trim the first 5 seconds", "a.mp3", "audio/mpeg")))
        assertEquals(setOf("compress_files"), ArtifactOperationIntent.requestedTools(message("اضغطه", "a.bin", "application/octet-stream")))
        assertEquals(setOf("process_image"), ArtifactOperationIntent.requestedTools(message("صغر حجمها", "a.jpg", "image/jpeg")))
    }

    @Test
    fun aFileNameIsNotARequest() {
        assertEquals(emptySet<String>(), ArtifactOperationIntent.requestedTools(message("ما هذا؟", "zip trim video.mp4", "video/mp4")))
        assertEquals(null, ArtifactOperationIntent.attachmentTool("صف هذا الفيديو", "video/mp4"))
    }
}
