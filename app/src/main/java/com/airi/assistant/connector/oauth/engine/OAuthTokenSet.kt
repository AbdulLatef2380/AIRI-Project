package com.airi.assistant.connector.oauth.engine

import org.json.JSONObject

/** Provider tokens for one connection. Lives only in encrypted device storage. */
data class OAuthTokenSet(
    val accessToken: String,
    val refreshToken: String? = null,
    val tokenType: String = "bearer",
    val expiresAtMs: Long? = null,
    val refreshExpiresAtMs: Long? = null,
    /** Scopes the provider reported, not the ones requested. Empty = provider reports none. */
    val grantedScopes: Set<String> = emptySet(),
) {
    fun isAccessValid(nowMs: Long, skewMs: Long = ACCESS_SKEW_MS): Boolean =
        expiresAtMs?.let { it - skewMs > nowMs } ?: true

    fun canRefresh(nowMs: Long): Boolean =
        !refreshToken.isNullOrBlank() && (refreshExpiresAtMs?.let { it > nowMs } ?: true)

    fun toJson(): String = JSONObject().apply {
        put("a", accessToken)
        refreshToken?.let { put("r", it) }
        put("t", tokenType)
        expiresAtMs?.let { put("e", it) }
        refreshExpiresAtMs?.let { put("re", it) }
        put("s", org.json.JSONArray(grantedScopes.sorted()))
    }.toString()

    override fun toString(): String =
        "OAuthTokenSet(accessToken=<redacted>, refreshToken=<redacted>, expiresAtMs=$expiresAtMs, scopes=$grantedScopes)"

    companion object {
        const val ACCESS_SKEW_MS = 60_000L

        fun fromJson(json: String): OAuthTokenSet? = runCatching {
            val o = JSONObject(json)
            val access = o.optString("a").takeIf { it.isNotBlank() } ?: return null
            val scopes = o.optJSONArray("s")?.let { arr ->
                (0 until arr.length()).map { arr.getString(it) }.toSet()
            }.orEmpty()
            OAuthTokenSet(
                accessToken = access,
                refreshToken = o.optString("r").takeIf { it.isNotBlank() },
                tokenType = o.optString("t", "bearer"),
                expiresAtMs = if (o.has("e")) o.getLong("e") else null,
                refreshExpiresAtMs = if (o.has("re")) o.getLong("re") else null,
                grantedScopes = scopes,
            )
        }.getOrNull()

        /**
         * Parses an RFC 6749 token response. [previous] supplies a refresh token when the
         * provider does not rotate it (e.g. Figma). Scope separators: space or comma (GitHub).
         */
        fun fromTokenResponse(o: JSONObject, nowMs: Long, previous: OAuthTokenSet? = null): OAuthTokenSet? {
            val access = o.optString("access_token").takeIf { it.isNotBlank() } ?: return null
            val expiresIn = if (o.has("expires_in")) o.optLong("expires_in", 0L).takeIf { it > 0 } else null
            val refreshIn = if (o.has("refresh_token_expires_in")) o.optLong("refresh_token_expires_in", 0L).takeIf { it > 0 } else null
            val newRefresh = o.optString("refresh_token").takeIf { it.isNotBlank() }
            val scopes = o.optString("scope").split(' ', ',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
            return OAuthTokenSet(
                accessToken = access,
                refreshToken = newRefresh ?: previous?.refreshToken,
                tokenType = o.optString("token_type", "bearer").ifBlank { "bearer" },
                expiresAtMs = expiresIn?.let { nowMs + it * 1000 },
                refreshExpiresAtMs = if (newRefresh != null) refreshIn?.let { nowMs + it * 1000 } else previous?.refreshExpiresAtMs,
                grantedScopes = if (scopes.isEmpty()) previous?.grantedScopes.orEmpty() else scopes,
            )
        }
    }
}

/** Encrypted per-connection token persistence. */
interface OAuthTokenVault {
    fun read(connectionKey: String): OAuthTokenSet?
    /** Must return true only after the value is durably readable. */
    fun write(connectionKey: String, tokens: OAuthTokenSet): Boolean
    fun clear(connectionKey: String)
}

class InMemoryOAuthTokenVault : OAuthTokenVault {
    private val map = java.util.concurrent.ConcurrentHashMap<String, OAuthTokenSet>()
    override fun read(connectionKey: String) = map[connectionKey]
    override fun write(connectionKey: String, tokens: OAuthTokenSet): Boolean { map[connectionKey] = tokens; return true }
    override fun clear(connectionKey: String) { map.remove(connectionKey) }
}
