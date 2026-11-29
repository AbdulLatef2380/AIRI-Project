package com.airi.assistant.integrations.google

/**
 * Restoration re-runs a silent authorization for grants saved earlier. It is a
 * background refresh, so a transient failure there (network, Play Services
 * hiccup, a consent request that surfaces only on explicit user action) must not
 * downgrade a surface that is currently connected, healthy, and backed by a live
 * access token for exactly the granted scopes.
 *
 * Real expiry or revocation is still detected where it matters: when the token
 * is used, or when the user explicitly re-authorizes.
 */
internal object GoogleRestorePolicy {
    fun shouldKeepHealthyState(
        wasConnected: Boolean,
        wasHealthy: Boolean,
        liveSessionScopes: Set<String>?,
        grantedScopes: Set<String>,
    ): Boolean = wasConnected && wasHealthy &&
        grantedScopes.isNotEmpty() && liveSessionScopes != null && liveSessionScopes == grantedScopes
}
