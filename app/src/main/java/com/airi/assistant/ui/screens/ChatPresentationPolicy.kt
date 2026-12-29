package com.airi.assistant.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.LayoutDirection
import com.airi.assistant.ui.text.LanguageRuntimeManager

/** Pure presentation rules shared by the chat UI and its unit tests. */
internal object ChatPresentationPolicy {
    enum class MessageLength { SHORT, MEDIUM, LONG, VERY_LONG }

    fun textDirection(text: String): LayoutDirection =
        LanguageRuntimeManager.toLayoutDirection(LanguageRuntimeManager.analyseDirection(text))

    /** Place the assistant mark at the message's visual end for right-to-left replies. */
    fun assistantAvatarAtEnd(text: String): Boolean = textDirection(text) == LayoutDirection.Rtl

    fun classifyLength(text: String): MessageLength = when {
        text.length > 4000 -> MessageLength.VERY_LONG
        text.length > 200 -> MessageLength.LONG
        text.length > 40 -> MessageLength.MEDIUM
        else -> MessageLength.SHORT
    }

    /** Maximum user-turn width as a fraction of the available chat width. */
    fun userBubbleFraction(text: String): Float = 0.82f

    /** User bubbles stay at the required physical-left position in every locale. */
    fun userBubbleArrangement(): Arrangement.Horizontal = Arrangement.Absolute.Left

    /** Assistant rows retain their existing physical-left placement in every locale. */
    fun assistantBubbleArrangement(): Arrangement.Horizontal = Arrangement.Absolute.Left

    /** A frozen on-device model stays loaded, but must not be treated as the active one. */
    fun localIsActive(localFrozen: Boolean, localReady: Boolean, cloudReady: Boolean): Boolean =
        localReady && !(localFrozen && cloudReady)

    fun humanModelLabel(rawId: String, isLocal: Boolean, isCloud: Boolean): String {
        if (rawId.isBlank()) return if (isLocal) "Local" else if (isCloud) "Cloud" else "Auto"
        val normalized = rawId.lowercase()
        return when {
            isLocal -> "Local Llama"
            // Report 1, item 38 (stage 28): name the model that is actually configured
            // instead of showing "Gemini Flash" for every Gemini id.
            normalized.contains("gemini") && normalized.contains("flash") && normalized.contains("lite") -> "Gemini Flash Lite"
            normalized.contains("gemini") && normalized.contains("flash") -> "Gemini Flash"
            normalized.contains("gemini") && normalized.contains("pro") -> "Gemini Pro"
            normalized.contains("gemini") -> "Gemini"
            normalized.contains("claude") -> "Claude"
            normalized.contains("llama") -> if (isCloud) "Llama" else "Local Llama"
            normalized.contains("openai") || normalized.contains("gpt") -> "OpenAI"
            isCloud -> "Cloud"
            else -> "Auto"
        }
    }
}

internal fun chatTextDirection(text: String): LayoutDirection =
    ChatPresentationPolicy.textDirection(text)
