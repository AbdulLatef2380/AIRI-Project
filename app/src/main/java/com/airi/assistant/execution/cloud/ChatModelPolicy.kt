package com.airi.assistant.execution.cloud

/**
 * Which provider model ids can hold a chat turn with tools.
 *
 * Music, speech, image, video, embedding, robotics and batch-only ids cannot. Google's image models
 * are also published as "nano-banana" without "-image" in the id, and Nano Banana does not accept
 * function declarations, so a chat turn sent to it cannot reach any AIRI tool.
 */
object ChatModelPolicy {
    private val NON_CHAT = Regex(
        "lyria|tts|transcribe|imagen|-image|nano-banana|gemini-omni|dall-e|veo|embed|robotics|computer-use|" +
            "aqa|native-audio|-live|whisper|:batch"
    )

    fun isChatModel(modelId: String): Boolean = !NON_CHAT.containsMatchIn(modelId.lowercase())
}
