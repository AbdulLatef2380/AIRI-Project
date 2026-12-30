package com.airi.assistant.agent.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Bookmarks, history and open tabs, kept on the device only. */
class BrowserStore(context: Context) {
    data class Page(val url: String, val title: String)

    private val prefs = context.getSharedPreferences("airi_browser", Context.MODE_PRIVATE)

    var blockAds: Boolean
        get() = prefs.getBoolean("block_ads", true)
        set(value) = prefs.edit().putBoolean("block_ads", value).apply()

    var textZoom: Int
        get() = prefs.getInt("text_zoom", 100)
        set(value) = prefs.edit().putInt("text_zoom", value).apply()

    var engine: String
        get() = prefs.getString("engine", null) ?: "Google"
        set(value) = prefs.edit().putString("engine", value).apply()

    fun read(key: String): List<Page> = cache.getOrPut(key) { load(key) }

    private fun load(key: String): List<Page> = runCatching {
        val a = JSONArray(prefs.getString(key, "[]"))
        List(a.length()) { a.getJSONObject(it).let { o -> Page(o.getString("u"), o.optString("t")) } }
    }.getOrDefault(emptyList())

    fun write(key: String, pages: List<Page>) {
        if (cache[key] == pages) return
        cache[key] = pages
        val a = JSONArray()
        pages.forEach { a.put(JSONObject().put("u", it.url).put("t", it.title)) }
        prefs.edit().putString(key, a.toString()).apply()
    }

    fun visit(url: String, title: String) {
        if (!url.startsWith("https://")) return
        write(HISTORY, (listOf(Page(url, title)) + read(HISTORY).filter { it.url != url }).take(300))
    }

    /** Returns true when the page is now bookmarked. */
    fun toggleBookmark(url: String, title: String): Boolean {
        val all = read(BOOKMARKS)
        val exists = all.any { it.url == url }
        write(BOOKMARKS, if (exists) all.filter { it.url != url } else listOf(Page(url, title)) + all)
        return !exists
    }

    companion object {
        /** Main-thread only, like every caller. */
        private val cache = HashMap<String, List<Page>>()

        const val BOOKMARKS = "bookmarks"
        const val HISTORY = "history"
        const val TABS = "tabs"
    }
}
