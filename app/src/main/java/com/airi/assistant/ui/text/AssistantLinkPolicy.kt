package com.airi.assistant.ui.text

import android.net.Uri

/** A link detected in assistant content, classified before any platform action. */
data class AssistantLink(
    val raw: String,
    val uri: Uri,
    val kind: Kind,
) {
    enum class Kind {
        /** AIRI-owned routes such as artifacts, runs, documents, and shortcuts. */
        INTERNAL_AIRI,
        /** Android content-provider documents/attachments. */
        LOCAL_CONTENT,
        /** A private local file reference; it is never sent to a browser. */
        LOCAL_FILE,
        /** http(s) website; always requires the external-link review surface. */
        EXTERNAL_WEB,
        /** mailto/tel/geo/market/intent and other app-dispatch links. */
        EXTERNAL_APP,
    }

    val isExternal: Boolean
        get() = kind == Kind.EXTERNAL_WEB || kind == Kind.EXTERNAL_APP

    val displayValue: String
        get() = when (kind) {
            Kind.EXTERNAL_WEB -> uri.host?.ifBlank { uri.toString() } ?: uri.toString()
            Kind.EXTERNAL_APP -> uri.scheme?.uppercase() ?: uri.toString()
            Kind.INTERNAL_AIRI, Kind.LOCAL_CONTENT, Kind.LOCAL_FILE -> uri.path?.takeIf { it.isNotBlank() } ?: uri.toString()
        }
}

/**
 * Central trust boundary for links rendered from assistant text.
 * This is deliberately pure so every link shape can be contract-tested without Android UI.
 */
object AssistantLinkPolicy {
    private val safeAiriHosts = setOf("artifact", "agent", "document", "attachment", "shortcut", "referral")
    private val externalAppSchemes = setOf("mailto", "tel", "sms", "geo", "market", "intent", "zoommtg", "slack", "whatsapp")

    fun classify(candidate: String): AssistantLink? {
        val raw = candidate.trim().trim('<', '>')
        if (raw.isBlank() || raw.any { it.isISOControl() } || raw.length > 4096) return null
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        return when (scheme) {
            "http", "https" -> if (!uri.host.isNullOrBlank() && uri.userInfo == null) {
                AssistantLink(raw, uri, AssistantLink.Kind.EXTERNAL_WEB)
            } else null
            "airi" -> if (uri.host?.lowercase() in safeAiriHosts && uri.path.orEmpty().length <= 512) {
                AssistantLink(raw, uri, AssistantLink.Kind.INTERNAL_AIRI)
            } else null
            "content" -> if (!uri.authority.isNullOrBlank()) {
                AssistantLink(raw, uri, AssistantLink.Kind.LOCAL_CONTENT)
            } else null
            "file" -> if (uri.path?.isNotBlank() == true) {
                AssistantLink(raw, uri, AssistantLink.Kind.LOCAL_FILE)
            } else null
            in externalAppSchemes -> AssistantLink(raw, uri, AssistantLink.Kind.EXTERNAL_APP)
            else -> null
        }
    }

    fun isMarkdownLinkStart(text: String, start: Int): Boolean =
        start < text.length && text[start] == '['

    /** Conservative bare-link matcher; punctuation is removed by [trimTrailingPunctuation]. */
    fun bareLinkAt(text: String, start: Int): String? {
        val tail = text.substring(start)
        val match = Regex("^(?:https?://|www\\.)[^\\s<>\\\"]+").find(tail) ?: return null
        return trimTrailingPunctuation(match.value).takeIf { it.isNotBlank() }
    }

    fun trimTrailingPunctuation(value: String): String = value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '،', '؛', '؟')
}
