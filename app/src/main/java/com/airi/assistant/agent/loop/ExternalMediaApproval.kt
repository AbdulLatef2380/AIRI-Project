package com.airi.assistant.agent.loop

import com.airi.assistant.attachments.ArtifactToolRegistry

/**
 * Prompt-media tools send the prompt to an outside service and can cost money,
 * so each call is shown to the person before anything leaves the device.
 */
internal object ExternalMediaApproval {
    fun applies(toolName: String): Boolean = toolName in ArtifactToolRegistry.PROMPT_MEDIA_TOOLS

    data class Text(val action: String, val details: String)

    fun describe(toolName: String, args: Map<String, String>, provider: String, arabic: Boolean): Text {
        val video = toolName == "generate_video_from_prompt"
        val music = toolName == "generate_music_from_prompt"
        val kind = when {
            video -> if (arabic) "فيديو" else "video"
            music -> if (arabic) "مقطع موسيقي" else "music"
            else -> if (arabic) "صورة" else "image"
        }
        val prompt = args["prompt"].orEmpty().trim().let { if (it.length > 400) it.take(400) + "…" else it }
        val lines = mutableListOf<String>()
        lines += if (arabic) "الخدمة: $provider" else "Service: $provider"
        if (video) {
            val seconds = args["duration_seconds"]?.toIntOrNull() ?: 5
            val ratio = args["aspect_ratio"] ?: "16:9"
            lines += if (arabic) "المدة: $seconds ثانية · الأبعاد: $ratio" else "Length: $seconds s · Aspect: $ratio"
        }
        lines += if (arabic) "الوصف الذي سيُرسل:\n$prompt" else "Prompt that will be sent:\n$prompt"
        lines += if (arabic) "قد تُحتسب رسوم أو تُستهلك حصتك. لم يُرسل شيء بعد."
        else "This may incur charges or use your quota. Nothing has been sent yet."
        return Text(
            action = if (arabic) "إنشاء $kind عبر $provider" else "Create $kind with $provider",
            details = lines.joinToString("\n"),
        )
    }
}
