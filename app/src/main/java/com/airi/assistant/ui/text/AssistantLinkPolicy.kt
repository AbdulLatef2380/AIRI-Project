package com.airi.assistant.ui.text

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** A link detected in assistant content, classified before any platform action. */
data class AssistantLink(
    val raw: String,
    val uri: URI,
    val kind: Kind,
) {
    enum class Kind {
        /** AIRI-owned routes such as artifacts, runs, documents, and shortcuts. */
        INTERNAL_AIRI,
        /** An in-message anchor; it never leaves the AIRI surface. */
        INTERNAL_ANCHOR,
        /** Android content-provider documents/attachments. */
        LOCAL_CONTENT,
        /** A private local file reference; it is never sent to a browser. */
        LOCAL_FILE,
        /** A verified cloud artifact URL carrying an AIRI file identifier. */
        AIRI_ATTACHMENT,
        /** http(s) website; always requires the external-link review surface. */
        EXTERNAL_WEB,
        /** mailto/tel/geo/market/intent and other app-dispatch links. */
        EXTERNAL_APP,
    }

    val isExternal: Boolean
        get() = kind == Kind.EXTERNAL_WEB || kind == Kind.EXTERNAL_APP || kind == Kind.AIRI_ATTACHMENT

    val displayValue: String
        get() = when (kind) {
            Kind.EXTERNAL_WEB -> uri.host?.ifBlank { uri.toString() } ?: uri.toString()
            Kind.EXTERNAL_APP -> uri.scheme?.uppercase() ?: uri.toString()
            Kind.AIRI_ATTACHMENT -> AssistantLinkPolicy.attachmentId(uri)?.let { "AIRI attachment · $it" } ?: uri.host.orEmpty()
            Kind.INTERNAL_AIRI, Kind.INTERNAL_ANCHOR, Kind.LOCAL_CONTENT, Kind.LOCAL_FILE -> uri.path?.takeIf { it.isNotBlank() } ?: uri.toString()
        }
}

/**
 * Central trust boundary for links rendered from assistant text.
 * This is deliberately pure so every link shape can be contract-tested without Android UI.
 */
object AssistantLinkPolicy {
    private val safeAiriHosts = setOf("artifact", "agent", "document", "attachment", "shortcut", "referral")
    private val externalAppSchemes = setOf(
        "mailto", "tel", "sms", "geo", "market", "intent",
        "zoommtg", "slack", "whatsapp", "telegram", "tg", "signal",
        "discord", "skype", "msteams", "teams", "line", "viber",
        "spotify", "youtube", "googlechrome", "fb", "instagram",
        "github", "twitter", "x", "weixin", "smb",
    )

    fun classify(candidate: String, allowExternalWeb: Boolean = true): AssistantLink? {
        val raw = candidate.trim().trim('<', '>')
        if (raw.isBlank() || raw.any { it.isISOControl() } || raw.length > 4096) return null
        // java.net.URI is deterministic in local JVM tests; android.net.Uri's
        // mockable SDK implementation returns null/defaults outside a device.
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (uri.rawAuthority?.contains('@') == true && uri.rawUserInfo != null) return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        return when (scheme) {
            "http", "https" -> if (!uri.host.isNullOrBlank() && uri.rawUserInfo == null) {
                if (isVerifiedAttachment(uri)) AssistantLink(raw, uri, AssistantLink.Kind.AIRI_ATTACHMENT)
                else if (allowExternalWeb) AssistantLink(raw, uri, AssistantLink.Kind.EXTERNAL_WEB) else null
            } else null
            "" -> if (isAnchor(raw)) AssistantLink(raw, uri, AssistantLink.Kind.INTERNAL_ANCHOR) else null
            "airi" -> if (uri.host?.lowercase() in safeAiriHosts && uri.path.orEmpty().length <= 512) {
                AssistantLink(raw, uri, AssistantLink.Kind.INTERNAL_AIRI)
            } else null
            "content" -> if (!uri.rawAuthority.isNullOrBlank()) {
                AssistantLink(raw, uri, AssistantLink.Kind.LOCAL_CONTENT)
            } else null
            "file" -> if (uri.path?.isNotBlank() == true) {
                AssistantLink(raw, uri, AssistantLink.Kind.LOCAL_FILE)
            } else null
            in externalAppSchemes -> AssistantLink(raw, uri, AssistantLink.Kind.EXTERNAL_APP)
            else -> null
        }
    }

    private fun isAnchor(raw: String): Boolean = raw.startsWith("#") &&
        raw.length <= 256 && raw.substring(1).matches(Regex("[A-Za-z0-9_-]+"))

    /** Extracts only public URLs that a tool result actually returned. */
    fun verifiedExternalLinksFromToolText(text: String): Set<String> = buildSet {
        Regex("https?://[^\\s<>\\\"]+").findAll(text).forEach { match ->
            val candidate = trimTrailingPunctuation(match.value)
            classify(candidate, allowExternalWeb = true)
                ?.takeIf { it.kind == AssistantLink.Kind.EXTERNAL_WEB }
                ?.let { add(it.raw) }
        }
    }

    fun attachmentId(uri: URI): String? {
        val allowed = setOf("artifactId", "artifact_id", "attachmentId", "attachment_id", "fileId", "file_id")
        return uri.rawQuery.orEmpty().split('&').asSequence().mapNotNull { pair ->
            val key = pair.substringBefore('=')
            if (runCatching { URLDecoder.decode(key, StandardCharsets.UTF_8.name()) }.getOrNull() !in allowed) return@mapNotNull null
            val rawValue = pair.substringAfter('=', "")
            runCatching { URLDecoder.decode(rawValue, StandardCharsets.UTF_8.name()) }
                .getOrNull()?.trim()?.takeIf { it.isNotBlank() && it.length <= 256 && it.none(Char::isISOControl) }
        }.firstOrNull()
    }

    private fun isVerifiedAttachment(uri: URI): Boolean = attachmentId(uri) != null &&
        uri.host?.lowercase()?.let { host ->
            host.endsWith(".airi.app") || host == "airi.app" || host.endsWith(".airi.dev") || host == "airi.dev"
        } == true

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
