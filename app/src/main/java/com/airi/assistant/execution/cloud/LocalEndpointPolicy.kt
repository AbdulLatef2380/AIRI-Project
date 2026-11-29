package com.airi.assistant.execution.cloud

import java.net.URI
import java.util.Locale

/** Validation shared by local-provider settings and the OpenAI-compatible executor. */
object LocalEndpointPolicy {
    private val cleartextLocalHosts = setOf("localhost", "127.0.0.1", "10.0.2.2")

    /**
     * Audit 3.4: release builds may allow HTTP to localhost / *.local only after the user turns on
     * "Allow HTTP on my local network" (see [setUserCleartextOptIn]). Debug builds always allow it.
     * Android's network_security_config cannot target IP ranges, so private IPs (192.168.x.x)
     * stay HTTPS-only; use a `.local` (mDNS) name for Ollama / LM Studio over plain HTTP.
     */
    @Volatile var userCleartextOptIn: Boolean = false
        private set

    private const val PREFS = "airi_local_server_prefs"
    private const val KEY_OPT_IN = "allow_local_cleartext"

    fun loadUserCleartextOptIn(context: android.content.Context) {
        userCleartextOptIn = runCatching {
            context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .getBoolean(KEY_OPT_IN, false)
        }.getOrDefault(false)
    }

    fun setUserCleartextOptIn(context: android.content.Context, enabled: Boolean) {
        userCleartextOptIn = enabled
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_OPT_IN, enabled).apply()
        }
    }

    private fun cleartextDefault(): Boolean = com.airi.assistant.BuildConfig.DEBUG || userCleartextOptIn

    fun normalizeAllowedEndpoint(raw: String, allowLocalCleartext: Boolean = cleartextDefault()): String? {
        val candidate = raw.trim()
        if (candidate.isBlank()) return null
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) return null
        val allowed = when (scheme) {
            "https" -> true
            "http" -> allowLocalCleartext && (host in cleartextLocalHosts || host.endsWith(".local"))
            else -> false
        }
        if (!allowed) return null
        return uri.toASCIIString().trimEnd('/')
    }

    fun isAllowed(raw: String, allowLocalCleartext: Boolean = cleartextDefault()): Boolean =
        normalizeAllowedEndpoint(raw, allowLocalCleartext) != null
}
