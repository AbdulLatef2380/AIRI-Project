package com.airi.assistant.ui.computer

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.airi.assistant.agent.browser.BrowserNavigationPolicy
import java.io.ByteArrayInputStream

/** HTTPS pages on public hosts only; everything the preview loads goes through this. */
internal fun previewableUrl(url: String): String? =
    BrowserNavigationPolicy.normalizePublicHttpUrl(url)?.takeIf { it.startsWith("https://", ignoreCase = true) }

/**
 * A read-only look at a source, inside the AIRI Computer. It shows the page as it is now, not what
 * the agent received. No scripts, cookies, file access, forms or downloads: anything interactive
 * belongs in the person's own browser.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun ComputerPageView(url: String, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        previewableUrl(request.url.toString()) == null

                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val scheme = request.url.scheme?.lowercase()
                        if (scheme == "data" || previewableUrl(request.url.toString()) != null) return null
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                }
                // A drag inside the page scrolls the page, not the sheet around it.
                setOnTouchListener { view, _ -> view.parent?.requestDisallowInterceptTouchEvent(true); false }
            }
        },
        update = { view -> previewableUrl(url)?.let { if (view.url != it) view.loadUrl(it) } },
        onRelease = { it.destroy() },
    )
}
