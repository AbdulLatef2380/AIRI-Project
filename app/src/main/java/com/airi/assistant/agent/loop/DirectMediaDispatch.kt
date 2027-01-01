package com.airi.assistant.agent.loop

import com.airi.assistant.ai.intent.ToolCall

/**
 * Runs an explicit image, video or music order without first asking the chat model to order it.
 *
 * Those tools take the user's description as their only required argument and use their own provider
 * model, so the chat model's turn added nothing but a long silent wait, or a failure when the
 * selected chat model was slow or could not call tools. The model still gets the next turn, with the
 * tool result, to answer the user.
 */
internal object DirectMediaDispatch {
    private val PROMPT_ONLY_TOOLS = setOf(
        "generate_image_from_prompt", "generate_video_from_prompt", "generate_music_from_prompt",
    )

    // Wording that points at something said earlier: only the model can fill that in.
    private val refersToContext = Regex(
        "(?<![\\p{L}])(?:[وفبكل]{0,2})(?:هذه|هذا|هذي|ذلك|تلك|نفس|نفسها|أعلاه|اعلاه|السابق|السابقة|مثلها|مثله|كما|" +
            "المرفق|المرفقة|الصورة|الفيديو|تعديل|عدلها|غيرها|أخرى|اخرى|(?<![0-9٠-٩] ?)ثانية)(?![\\p{L}])" +
            "|\\b(?:this|that|these|those|same|above|previous|earlier|it|them|another|again)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun toolCall(
        input: String,
        requiredTools: Set<String>,
        exposedTools: Set<String>,
        hasPriorConversation: Boolean,
        hasAttachments: Boolean,
    ): ToolCall? {
        val tool = requiredTools.singleOrNull() ?: return null
        if (tool !in PROMPT_ONLY_TOOLS || tool !in exposedTools || hasAttachments) return null
        val prompt = input.trim()
        if (prompt.isEmpty() || prompt.length > MAX_PROMPT_CHARS) return null
        if (hasPriorConversation && refersToContext.containsMatchIn(prompt)) return null
        val args = mutableMapOf("prompt" to prompt)
        val text = prompt.map { if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("")
        if (tool != "generate_music_from_prompt") {
            val video = tool == "generate_video_from_prompt"
            aspectRatio(text)?.takeIf { !video || it != "1:1" }?.let { args["aspect_ratio"] = it }
            if (video) {
                durationSeconds(text)?.let {
                    // Outside the supported range the model has to tell the user, not this shortcut.
                    if (it !in 3..15) return null
                    args["duration_seconds"] = it.toString()
                }
            }
        }
        return ToolCall(tool, args, id = "direct_$tool")
    }

    private const val MEDIA_NOUN =
        "(?:فيديو|مقطع|صورة|خلفية|video|clip|image|picture|photo|wallpaper)(?: [\\p{L}]+)?"

    private fun orientation(words: String) = Regex(
        "(?:$MEDIA_NOUN|بشكل|بوضع) (?:$words)|(?:$words) (?:video|clip|image|picture|photo|wallpaper|format)",
        RegexOption.IGNORE_CASE,
    )

    private val explicitRatio = Regex("(?<![0-9])(16:9|9:16|1:1)(?![0-9])")
    private val vertical = orientation("عمودي|عمودية|طولي|طولية|رأسي|رأسية|vertical")
    private val horizontal = orientation("أفقي|أفقية|افقي|افقية|عرضي|عرضية|horizontal|landscape|widescreen")
    private val square = orientation("مربع|مربعة|square")
    private val socialVertical = Regex("(?:ل|for )(?:ريلز|تيك ?توك|reels|tiktok)", RegexOption.IGNORE_CASE)
    private val duration = Regex(
        "(?<![0-9.])([0-9]{1,3})[ -]?(ثانية|ثواني|ثوان|seconds?|secs?|دقيقة|دقائق|minutes?)(?![\\p{L}])",
        RegexOption.IGNORE_CASE,
    )

    private fun aspectRatio(text: String): String? = explicitRatio.find(text)?.value ?: when {
        vertical.containsMatchIn(text) || socialVertical.containsMatchIn(text) -> "9:16"
        horizontal.containsMatchIn(text) -> "16:9"
        square.containsMatchIn(text) -> "1:1"
        else -> null
    }

    private fun durationSeconds(text: String): Int? = duration.find(text)?.let {
        val unit = it.groupValues[2].lowercase()
        val minutes = unit.startsWith("د") || unit.startsWith("min")
        it.groupValues[1].toInt() * if (minutes) 60 else 1
    }

    private const val MAX_PROMPT_CHARS = 4_000
}
