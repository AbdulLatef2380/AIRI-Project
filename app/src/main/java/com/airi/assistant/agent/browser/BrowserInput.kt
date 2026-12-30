package com.airi.assistant.agent.browser

import java.net.URLEncoder

/** Turns address-bar text into something safe to load. Pure JVM so it is unit-testable. */
object BrowserInput {
    private val SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)
    private val DOMAIN = Regex("^[^\\s/?#]+\\.[^\\s/?#.]{2,}(:\\d+)?([/?#]\\S*)?$")

    private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?([/?#]\\S*)?$")

    /** Host-only check for links the page itself provides, which may hold characters URI rejects. */
    fun isPublicHost(host: String?): Boolean = host != null && !HostAddressPolicy.isBlockedHost(host)

    val ENGINES = linkedMapOf(
        "Google" to "https://www.google.com/search",
        "DuckDuckGo" to "https://duckduckgo.com/",
        "Bing" to "https://www.bing.com/search",
    )

    @Volatile var engine = "Google"

    val searchUrl: String get() = ENGINES[engine] ?: ENGINES.getValue("Google")

    fun search(query: String): String = searchUrl + "?q=" + URLEncoder.encode(query, "UTF-8")

    private fun asciiHost(url: String): String {
        val host = url.removePrefix("https://").takeWhile { it !in "/?#:" }
        if (host.all { it.code < 128 }) return url
        val ascii = runCatching { java.net.IDN.toASCII(host) }.getOrNull() ?: return url
        return url.replaceFirst(host, ascii)
    }

    /** Null means empty, or an address that is not public. Cleartext is upgraded to https. */
    fun resolve(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val candidate = when {
            SCHEME.containsMatchIn(text) -> "https://" + SCHEME.replaceFirst(text, "")
            DOMAIN.matches(text) || IPV4.matches(text) -> "https://$text"
            else -> return search(text)
        }.replace(" ", "%20")
        return BrowserNavigationPolicy.normalizePublicHttpUrl(asciiHost(candidate))
    }
}
