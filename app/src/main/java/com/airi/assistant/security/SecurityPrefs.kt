package com.airi.assistant.security

import android.content.Context
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** App lock and lockdown flags. Lockdown covers clients that honour the default ProxySelector. */
object SecurityPrefs {
    @Volatile var lockdown = false
        private set
    private fun prefs(c: Context) = c.getSharedPreferences("airi_security", Context.MODE_PRIVATE)
    fun appLock(c: Context) = prefs(c).getBoolean("app_lock", false)
    fun setAppLock(c: Context, on: Boolean) = prefs(c).edit().putBoolean("app_lock", on).apply()
    fun setLockdown(c: Context, on: Boolean) {
        lockdown = on
        prefs(c).edit().putBoolean("lockdown", on).apply()
    }

    /** Must run before any HTTP client is built. */
    fun install(c: Context) {
        lockdown = prefs(c).getBoolean("lockdown", false)
        val system = ProxySelector.getDefault()
        val deadEnd = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 9)))
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = when {
                uri.host in setOf("localhost", "127.0.0.1", "::1") -> listOf(Proxy.NO_PROXY)
                lockdown -> deadEnd
                else -> system?.select(uri) ?: listOf(Proxy.NO_PROXY)
            }
            override fun connectFailed(uri: URI, sa: SocketAddress, e: IOException) {
                if (!lockdown) system?.connectFailed(uri, sa, e)
            }
        })
    }
}
