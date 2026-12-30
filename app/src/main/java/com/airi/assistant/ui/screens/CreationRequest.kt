package com.airi.assistant.ui.screens

import com.airi.assistant.ai.CapabilityIntentDetector

/**
 * Turns the words in the composer into the message sent while a creation mode is on.
 *
 * The input box only ever holds the user's own words. The mode, template, style and add-ons stay
 * visible as chips and are attached here, once, at send time.
 */
internal object CreationRequest {
    /** Commands and questions go out exactly as typed, and leave the mode on. */
    fun applies(words: String): Boolean {
        val text = words.trim()
        return text.isNotEmpty() && text.first() !in "/@" && text.last() !in "?؟？"
    }

    /** The lead is skipped when the words already ask for something to be generated. */
    fun compose(
        lead: String,
        words: String,
        extras: List<String>,
        wanted: CapabilityIntentDetector.Capability? = null,
    ): String {
        if (!applies(words)) return words
        val text = words.trim()
        val asksAlready = CapabilityIntentDetector.detectGenerationCapabilities(
            CapabilityIntentDetector.normalize(text),
        ).let { if (wanted == null) it.isNotEmpty() else wanted in it }
        return (listOf(if (asksAlready) text else "$lead: $text") + extras).joinToString("\n")
    }
}
