package com.airi.assistant.tools.execution

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.airi.assistant.agent.browser.HostAddressPolicy
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * SearchTool — multi-backend web search and page content extraction.
 *
 * Search backends (evaluated in order):
 *
 *   1. [searchBrave]       — Brave Search API (real web results, 20 ranked URLs + snippets)
 *                            Requires Brave API key in SecureApiKeyStore(BRAVE).
 *                            Free tier: 2000 queries/month.
 *                            Endpoint: https://api.search.brave.com/res/v1/web/search
 *
 *   2. [searchDuckDuckGo]  — DDG Instant Answers (free, no key, ~30% coverage)
 *                            Used as fallback when no Brave key is configured.
 *
 *   3. [searchViaIntent]   — Reports that a user-controlled browser hand-off is
 *                            required; it does not open a browser itself.
 *
 * Page content extraction:
 *
 *   [fetchViaJina]         — Jina AI Reader (r.jina.ai/{url}) — returns clean markdown
 *                            from any URL. Free: 1000 requests/day with no key.
 *                            Used by the fetch_url agent tool and by searchBrave
 *                            to enrich the top result with full page content.
 *
 *   [fetchPageContent]     — Direct OkHttp fetch with regex HTML stripping.
 *                            Fallback when Jina is unavailable or rate-limited.
 */
class SearchTool(
    private val context: Context,
    private val braveApiKey: String? = null   // injected from SecureApiKeyStore
) {
    private val TAG = "SearchTool"
    private val MAX_REDIRECTS = 5

    // Report 3, S5/S6: redirects are never followed automatically (each hop is
    // re-checked by SearchSourcePolicy in [executeWithCheckedRedirects]) and
    // names must resolve to public addresses only.
    private val httpClient = com.airi.assistant.net.SharedHttp.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(HostAddressPolicy.PublicOnlyDns)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", "AIRI-Assistant/2.0 (Android; ai-research-agent)")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .build()
            )
        }
        .build()

    // ──────────────────────────────────────────────────────────────────────────
    // PRIMARY: Brave Search API
    // ──────────────────────────────────────────────────────────────────────────

    /**
     * Query Brave Search API for real web results.
     *
     * Returns up to [count] ranked results with title, URL, and description.
     * Optionally enriches the top result with Jina-extracted page content.
     *
     * API docs: https://api.search.brave.com/app/documentation/web-search
     */
    suspend fun searchBrave(
        query:    String,
        count:    Int = 5,
        enrich:   Boolean = true    // fetch top result via Jina for full content
    ): BraveSearchResult = withContext(Dispatchers.IO) {
        val key = braveApiKey?.takeIf { it.isNotBlank() }
            ?: return@withContext BraveSearchResult(
                success = false, query = query, results = emptyList(),
                error = "No Brave API key configured. Add it in Settings → AI Models → Manage API Keys."
            )

        val url = "https://api.search.brave.com/res/v1/web/search" +
            "?q=${urlEncode(query)}&count=$count&search_lang=en&safesearch=moderate"

        Log.i(TAG, "BRAVE_SEARCH queryChars=${query.length}")

        return@withContext try {
            val response = httpClient.newCall(
                Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("Accept-Encoding", "gzip")
                    .header("X-Subscription-Token", key)
                    .build()
            ).execute()

            if (!response.isSuccessful) {
                val code = response.code
                response.body?.close()
                Log.w(TAG, "BRAVE_SEARCH_HTTP_FAILURE code=$code")
                return@withContext BraveSearchResult(
                    success = false, query = query, results = emptyList(),
                    error = "Brave search HTTP $code"
                )
            }

            val body = response.body?.string() ?: ""
            val json = JSONObject(body)
            val webResults = json.optJSONObject("web")?.optJSONArray("results") ?: JSONArray()

            val results = mutableListOf<SearchWebResult>()
            for (i in 0 until webResults.length()) {
                val item = webResults.getJSONObject(i)
                results += SearchWebResult(
                    title       = item.optString("title"),
                    url         = item.optString("url"),
                    description = item.optString("description"),
                    age         = item.optString("age")       // e.g. "2 days ago"
                )
            }

            Log.i(TAG, "BRAVE_SEARCH_COMPLETE queryChars=${query.length} results=${results.size}")

            // Enrich top result with full page content via Jina
            val topContent: String? = if (enrich && results.isNotEmpty()) {
                val top = results.first()
                val jinaResult = runCatching { fetchViaJina(top.url, maxChars = 3000) }.getOrNull()
                if (jinaResult?.success == true) jinaResult.content else null
            } else null

            BraveSearchResult(
                success      = true,
                query        = query,
                results      = results,
                topContent   = topContent,
                formattedSummary = formatBraveResults(results, topContent, query)
            )

        } catch (e: Exception) {
            Log.e(TAG, "BRAVE_SEARCH_FAILURE causeType=${e::class.simpleName}")
            BraveSearchResult(success = false, query = query, results = emptyList(),
                error = "Search error: ${e.message?.take(100)}")
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // PAGE CONTENT: Jina AI Reader
    // ──────────────────────────────────────────────────────────────────────────

    /**
     * Fetch and extract clean markdown text from [url] using Jina AI Reader.
     *
     * Jina Reader transforms any web page into readable markdown by:
     *   - Removing navigation, ads, and boilerplate
     *   - Rendering JavaScript-heavy pages
     *   - Returning structured markdown with headings and lists
     *
     * Free tier: 1000 requests/day with no API key.
     * Endpoint: https://r.jina.ai/{url}
     *
     * @param maxChars Maximum characters to return (default 4000)
     */
    suspend fun fetchViaJina(url: String, maxChars: Int = 4000): FetchResult =
        withContext(Dispatchers.IO) {
        val allowedUrl = when (val decision = SearchSourcePolicy.evaluateRead(url)) {
            is SearchSourcePolicy.Decision.ReadAllowed -> decision.normalizedUrl
            is SearchSourcePolicy.Decision.Blocked -> return@withContext FetchResult(false, url, "Fetch blocked: ${decision.reason}")
            else -> return@withContext FetchResult(false, url, "Fetch blocked by source policy")
        }
        if (!ExternalReaderPreferences.isJinaReaderEnabled(context)) {
            return@withContext FetchResult(false, url, "Jina Reader is disabled; third-party page reading is off")
        }
        Log.d(TAG, "JINA_FETCH urlChars=${allowedUrl.length}")
        return@withContext try {
            val jinaUrl = "https://r.jina.ai/${allowedUrl}"
            val outcome = executeWithCheckedRedirects(jinaUrl) { builder ->
                builder
                    .header("Accept", "text/markdown, text/plain")
                    .header("X-Return-Format", "markdown")
                    .header("X-Remove-Selector", "nav, header, footer, .ads, #sidebar")
            }
            val response = when (outcome) {
                is CheckedFetch.Ok -> outcome.response
                is CheckedFetch.Blocked -> return@withContext FetchResult(false, url, "Fetch blocked: ${outcome.reason}")
            }

            if (!response.isSuccessful) {
                val code = response.code
                response.close()
                return@withContext FetchResult(success = false, url = url,
                    content = "Jina fetch HTTP $code")
            }

            val raw = response.body?.string()?.trim() ?: ""
            // Strip the Jina preamble line "Title: ...\nURL: ...\nPublished..."
            val content = raw
                .lines()
                .dropWhile { it.startsWith("Title:") || it.startsWith("URL:") ||
                    it.startsWith("Published") || it.startsWith("Description:") || it.isBlank() }
                .joinToString("\n")
                .take(maxChars)
                .trim()

            Log.d(TAG, "JINA_FETCH_COMPLETE urlChars=${url.length} contentChars=${content.length}")
            FetchResult(success = content.isNotBlank(), url = url, content = content)

        } catch (e: Exception) {
            Log.e(TAG, "JINA_FETCH_FAILURE causeType=${e::class.simpleName}")
            FetchResult(success = false, url = url, content = "Fetch error: ${e.message?.take(80)}")
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // FALLBACK: DuckDuckGo Instant Answers
    // ──────────────────────────────────────────────────────────────────────────

    /**
     * Query DuckDuckGo Instant Answers API.
     * Free, no key, ~30% coverage of general queries.
     * Used as fallback when no Brave key is configured.
     */
    suspend fun searchDuckDuckGo(query: String): SearchResult = withContext(Dispatchers.IO) {
        val url = "https://api.duckduckgo.com/?q=${urlEncode(query)}&format=json&no_html=1&skip_disambig=1"
        Log.d(TAG, "DUCKDUCKGO_SEARCH queryChars=${query.length}")
        return@withContext try {
            val response = httpClient.newCall(Request.Builder().url(url).build()).execute()
            val body     = response.body?.string() ?: return@withContext noResult(query)
            val json     = JSONObject(body)

            val abstract_     = json.optString("Abstract").trim()
            val definition    = json.optString("Definition").trim()
            val answer        = json.optString("Answer").trim()
            val relatedTopics = json.optJSONArray("RelatedTopics")

            val summary = when {
                answer.isNotBlank()     -> answer
                abstract_.isNotBlank()  -> abstract_
                definition.isNotBlank() -> definition
                else -> {
                    val topics = mutableListOf<String>()
                    if (relatedTopics != null) {
                        for (i in 0 until minOf(relatedTopics.length(), 5)) {
                            val text = relatedTopics.optJSONObject(i)?.optString("Text")?.trim() ?: continue
                            if (text.isNotBlank()) topics += text
                        }
                    }
                    topics.joinToString("\n").ifBlank { "" }
                }
            }

            val sourceUrl = json.optString("AbstractURL").ifBlank { json.optString("DefinitionURL") }
            SearchResult(success = summary.isNotBlank(), query = query,
                summary = summary.ifBlank { "No instant answer available for: $query" },
                sourceUrl = sourceUrl)
        } catch (e: Exception) {
            Log.e(TAG, "DDG failed: ${e.message}")
            SearchResult(success = false, query = query, summary = "Search error: ${e.message}")
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // LAST RESORT: Intent-based search
    // ──────────────────────────────────────────────────────────────────────────

    fun searchViaIntent(query: String): SearchResult {
        // Browser hand-off must be initiated by a user-controlled UI surface.
        return SearchResult(
            success = false,
            query = query,
            summary = "No in-agent result was available; opening a web search requires user takeover.",
            userActionRequired = true,
            source = "browser_takeover_required"
        )
    }

    fun openInBrowser(url: String): Boolean {
        return when (SearchSourcePolicy.evaluateExternalOpen(url)) {
            is SearchSourcePolicy.Decision.RequiresUserTakeover -> false
            is SearchSourcePolicy.Decision.Blocked -> false
            else -> false
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // DIRECT FETCH (legacy fallback)
    // ──────────────────────────────────────────────────────────────────────────

    suspend fun fetchPageContent(url: String, maxLen: Int = 4000): FetchResult =
        withContext(Dispatchers.IO) {
        val allowedUrl = when (val decision = SearchSourcePolicy.evaluateRead(url)) {
            is SearchSourcePolicy.Decision.ReadAllowed -> decision.normalizedUrl
            is SearchSourcePolicy.Decision.Blocked -> return@withContext FetchResult(false, url, "Fetch blocked: ${decision.reason}")
            else -> return@withContext FetchResult(false, url, "Fetch blocked by source policy")
        }
        return@withContext try {
            val response = when (val outcome = executeWithCheckedRedirects(allowedUrl)) {
                is CheckedFetch.Ok -> outcome.response
                is CheckedFetch.Blocked -> return@withContext FetchResult(false, url, "Fetch blocked: ${outcome.reason}")
            }
            if (!response.isSuccessful) {
                val code = response.code
                response.close()
                return@withContext FetchResult(false, url, "HTTP $code")
            }
            val raw  = response.body?.string() ?: ""
            val text = raw
                .replace(Regex("""<script[^>]*>.*?</script>""", RegexOption.DOT_MATCHES_ALL), "")
                .replace(Regex("""<style[^>]*>.*?</style>""",  RegexOption.DOT_MATCHES_ALL), "")
                .replace(Regex("""<[^>]+>"""), " ")
                .replace(Regex("""\s{2,}"""), " ")
                .trim()
                .take(maxLen)
            FetchResult(success = true, url = url, content = text)
        } catch (e: Exception) {
            FetchResult(false, url, "Fetch error: ${e.message}")
        }
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Redirect-safe execution (Report 3, S5)
    // ──────────────────────────────────────────────────────────────────────────

    private sealed class CheckedFetch {
        data class Ok(val response: Response) : CheckedFetch()
        data class Blocked(val reason: String) : CheckedFetch()
    }

    /**
     * Executes a GET and follows redirects by hand, running every hop through
     * [SearchSourcePolicy.evaluateRead] before the next request is made. A public
     * URL that redirects to a private or loopback address is therefore refused.
     * The caller owns (and must close) the response of an [CheckedFetch.Ok].
     */
    private fun executeWithCheckedRedirects(
        initialUrl: String,
        configure: (Request.Builder) -> Request.Builder = { it }
    ): CheckedFetch {
        var current = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            val allowed = when (val decision = SearchSourcePolicy.evaluateRead(current)) {
                is SearchSourcePolicy.Decision.ReadAllowed -> decision.normalizedUrl
                is SearchSourcePolicy.Decision.Blocked ->
                    return CheckedFetch.Blocked(if (hop == 0) decision.reason else "redirect target rejected: ${decision.reason}")
                else -> return CheckedFetch.Blocked("not permitted by source policy")
            }
            val response = httpClient.newCall(configure(Request.Builder().url(allowed)).build()).execute()
            if (!response.isRedirect) return CheckedFetch.Ok(response)

            val location = response.header("Location")
            val base = response.request.url
            response.close()
            if (location.isNullOrBlank()) return CheckedFetch.Blocked("redirect without Location header")
            val next = base.resolve(location) ?: return CheckedFetch.Blocked("invalid redirect target")
            current = next.toString()
        }
        return CheckedFetch.Blocked("too many redirects")
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Formatting helpers
    // ──────────────────────────────────────────────────────────────────────────

    private fun formatBraveResults(
        results:    List<SearchWebResult>,
        topContent: String?,
        query:      String
    ): String {
        if (results.isEmpty()) return "No results found for: $query"
        val sb = StringBuilder()
        sb.append("Web search results for: \"$query\"\n\n")

        // If we have full content for the top result, lead with it
        if (topContent != null && topContent.isNotBlank()) {
            val top = results.first()
            sb.append("### ${top.title}\n")
            sb.append("Source: ${top.url}\n")
            if (top.age.isNotBlank()) sb.append("Published: ${top.age}\n")
            sb.append("\n$topContent\n\n")
            if (results.size > 1) {
                sb.append("### Other results:\n")
                results.drop(1).forEach { r ->
                    sb.append("• **${r.title}** — ${r.url}\n")
                    if (r.description.isNotBlank()) sb.append("  ${r.description.take(120)}\n")
                }
            }
        } else {
            // Snippet-only format when Jina unavailable
            results.forEachIndexed { idx, r ->
                sb.append("${idx + 1}. **${r.title}**\n")
                sb.append("   URL: ${r.url}\n")
                if (r.description.isNotBlank()) sb.append("   ${r.description.take(200)}\n")
                if (r.age.isNotBlank()) sb.append("   (${r.age})\n")
                sb.append("\n")
            }
        }
        return sb.toString().take(6000)
    }

    private fun urlEncode(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun noResult(q: String) = SearchResult(false, q, "No result for: $q")

    // ──────────────────────────────────────────────────────────────────────────
    // Data types
    // ──────────────────────────────────────────────────────────────────────────

    data class SearchResult(
        val success:   Boolean,
        val query:     String,
        val summary:   String,
        val sourceUrl: String = "",
        val userActionRequired: Boolean = false,
        val source: String = ""
    )

    data class SearchWebResult(
        val title:       String,
        val url:         String,
        val description: String,
        val age:         String = ""
    )

    data class BraveSearchResult(
        val success:          Boolean,
        val query:            String,
        val results:          List<SearchWebResult>,
        val topContent:       String?  = null,
        val formattedSummary: String   = "",
        val error:            String   = ""
    ) {
        /** Convenience: the string to return to the agent as the tool result. */
        fun toAgentString(): String = when {
            !success        -> error.ifBlank { "Search failed for: $query" }
            formattedSummary.isNotBlank() -> formattedSummary
            results.isNotEmpty() -> results.joinToString("\n") { "• ${it.title}: ${it.url}" }
            else -> "No results for: $query"
        }
    }

    data class FetchResult(
        val success:  Boolean,
        val url:      String,
        val content:  String
    )
}
