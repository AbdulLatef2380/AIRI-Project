package com.airi.assistant.agent.browser

/** A short list of well-known ad and tracker domains, matched with their subdomains. */
object AdBlocker {
    private val DOMAINS = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com",
        "adnxs.com", "adsrvr.org", "amazon-adsystem.com", "taboola.com", "outbrain.com", "criteo.com",
        "criteo.net", "pubmatic.com", "rubiconproject.com", "openx.net", "moatads.com", "scorecardresearch.com",
        "quantserve.com", "popads.net", "popcash.net", "propellerads.com", "adsterra.com", "mgid.com",
        "hotjar.com", "mc.yandex.ru", "applovin.com", "unityads.unity3d.com",
    )

    fun blocks(host: String): Boolean {
        var name = host.lowercase().trimEnd('.')
        while ('.' in name) {
            if (name in DOMAINS) return true
            name = name.substringAfter('.')
        }
        return false
    }
}
