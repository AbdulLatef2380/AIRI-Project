package com.airi.assistant.agent.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectMediaDispatchTest {
    private val media = setOf(
        "generate_image_from_prompt", "generate_video_from_prompt", "generate_music_from_prompt",
    )

    private fun call(
        input: String, prior: Boolean = false, attachments: Boolean = false, required: Set<String> = setOf("generate_image_from_prompt"),
    ) = DirectMediaDispatch.toolCall(input, required, media, prior, attachments)

    @Test
    fun explicitSelfContainedOrderRunsTheToolWithTheUsersWords() {
        assertEquals("ارسم قطة برتقالية", call("ارسم قطة برتقالية", prior = true)?.params?.get("prompt"))
    }

    @Test
    fun anythingThatNeedsTheModelStaysWithTheModel() {
        assertNull(call("أنشئ صورة بهذه المواصفات", prior = true))
        assertNull(call("make the same image in blue", prior = true))
        assertNull(call("صمم شعار", attachments = true))
        assertNull(call("صورة وملف", required = setOf("generate_image_from_prompt", "write_file")))
        assertNull(call("أنشئ عرض", required = setOf("generate_presentation")))
    }

    @Test
    fun statedShapeAndDurationReachTheTool() {
        val video = setOf("generate_video_from_prompt")
        val params = call("أنشئ فيديو عمودي لقطة مدته ١٠ ثانية", prior = true, required = video)?.params
        assertEquals("9:16", params?.get("aspect_ratio"))
        assertEquals("10", params?.get("duration_seconds"))
        assertEquals("16:9", call("ارسم صورة أفقية لجبل")?.params?.get("aspect_ratio"))
        assertNull(call("draw a vertical garden")?.params?.get("aspect_ratio"))
        assertNull(call("make a video of 2 minutes", required = video))
    }
}
