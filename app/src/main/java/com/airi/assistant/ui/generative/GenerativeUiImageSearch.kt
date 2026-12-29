package com.airi.assistant.ui.generative

import java.net.URLEncoder
import org.json.JSONObject

/** One freely licensed picture found for an image block's `query`. */
data class FoundImage(val url: String, val pageUrl: String, val credit: String)

/**
 * Resolves an image query against Wikimedia Commons (no key, free licences). This file only
 * builds the request and reads the answer; the network call stays in the image loader's client.
 */
internal object GenerativeUiImageSearch {
    const val HOST = "commons.wikimedia.org"
    private const val MAX_CREDIT_CHARS = 80
    private val tags = Regex("<[^>]*>")

    fun requestUrl(query: String): String =
        "https://$HOST/w/api.php?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=5" +
            "&prop=imageinfo&iiprop=url%7Cmime%7Cextmetadata&iiurlwidth=960&gsrsearch=" +
            URLEncoder.encode("filetype:bitmap $query", "UTF-8")

    /** The best ranked result whose thumbnail passes the URL policy, or null. */
    fun parse(body: String): FoundImage? {
        val pages = runCatching { JSONObject(body) }.getOrNull()
            ?.optJSONObject("query")?.optJSONObject("pages") ?: return null
        val ranked = buildList {
            val keys = pages.keys()
            while (keys.hasNext()) pages.optJSONObject(keys.next())?.let(::add)
        }.sortedBy { it.optInt("index", Int.MAX_VALUE) }
        return ranked.firstNotNullOfOrNull { page ->
            val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@firstNotNullOfOrNull null
            val url = info.optString("thumburl")
            val pageUrl = info.optString("descriptionurl")
            if (!allowed(url) || !allowed(pageUrl)) return@firstNotNullOfOrNull null
            val meta = info.optJSONObject("extmetadata")
            val credit = listOf("Artist", "LicenseShortName")
                .mapNotNull { key -> meta?.optJSONObject(key)?.optString("value") }
                .map { GenerativeUiTextSanitizer.clean(it.replace(tags, " ")).replace(Regex("\\s+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" · ") { GenerativeUiTextSanitizer.truncate(it, MAX_CREDIT_CHARS) }
            FoundImage(url, pageUrl, credit)
        }
    }

    private fun allowed(url: String): Boolean =
        runCatching { GenerativeUiImageSourcePolicy.isAllowed(java.net.URI(url)) }.getOrDefault(false)
}
