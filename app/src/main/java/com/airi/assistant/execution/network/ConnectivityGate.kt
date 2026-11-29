package com.airi.assistant.execution.network

import android.content.Context
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Connectivity boundary for the cloud backend (audit 4.4). Lets the backend wait for the network
 * to come back instead of burning its retry budget (and the user's time) on requests that cannot
 * succeed, and keeps the backend unit-testable without an Android [Context].
 */
interface ConnectivityGate {
    /** Synchronous snapshot: true when a validated internet network is active. */
    fun isOnline(): Boolean

    /**
     * Returns true immediately when online; otherwise suspends until the network returns or
     * [timeoutMs] elapses (false). Cancellation-safe: the underlying callback is unregistered.
     */
    suspend fun awaitOnline(timeoutMs: Long): Boolean

    companion object {
        /** Wait budget before a request fails with a clear "no connection" message. */
        const val DEFAULT_WAIT_MS = 20_000L

        /** Assume-online gate for tests and contexts without connectivity information. */
        val AlwaysOnline: ConnectivityGate = object : ConnectivityGate {
            override fun isOnline(): Boolean = true
            override suspend fun awaitOnline(timeoutMs: Long): Boolean = true
        }
    }
}

class AndroidConnectivityGate(context: Context) : ConnectivityGate {
    private val appContext = context.applicationContext ?: context

    override fun isOnline(): Boolean = runCatching { ConnectivityMonitor.isOnline(appContext) }
        .getOrDefault(true) // an unreadable state must not block requests

    override suspend fun awaitOnline(timeoutMs: Long): Boolean {
        if (isOnline()) return true
        if (timeoutMs <= 0) return false
        return withTimeoutOrNull(timeoutMs) {
            ConnectivityMonitor.observe(appContext).first { it }
        } == true
    }
}
