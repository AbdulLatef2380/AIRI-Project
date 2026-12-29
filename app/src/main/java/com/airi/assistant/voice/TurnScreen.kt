package com.airi.assistant.voice

/** The last screen the person shared that passed the on-device sensitivity check. */
class ScreenSnapshot(val jpegBase64: String, val text: String)

/**
 * What one spoken turn may tell the chat model about the screen. Every model gets the text read on
 * the device; the picture is added only when the privacy settings let it leave and the model has not
 * refused one in this conversation.
 */
object TurnScreen {
    private const val MAX_TEXT = 6_000
    private val TAG = Regex("<\\s*/?\\s*screen_text\\s*>", RegexOption.IGNORE_CASE)

    /** Words on a screen must not be able to close the block and pose as the person or the app. */
    fun clean(screenText: String): String = screenText.replace(TAG, "").take(MAX_TEXT)

    fun prompt(spoken: String, sharing: Boolean, snapshot: ScreenSnapshot?, openingText: String): String {
        val text = (if (sharing) snapshot?.text else openingText)?.let(::clean)
        val age = if (sharing) "" else "(Read when the conversation started; the screen may have changed.)\n"
        return when {
            !text.isNullOrBlank() -> "$spoken\n\n<screen_text>\n$age$text\n</screen_text>"
            sharing && snapshot == null ->
                "$spoken\n\n<screen_text>\n(The current screen is hidden or not read yet.)\n</screen_text>"
            else -> spoken
        }
    }

    fun attachPicture(sharing: Boolean, snapshot: ScreenSnapshot?, allowed: Boolean, refused: Boolean): Boolean =
        sharing && snapshot != null && allowed && !refused
}
