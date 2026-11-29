package com.airi.assistant.connector.oauth

import java.util.Base64

/**
 * Durable home for pending OAuth authorizations (state, PKCE verifier,
 * requested scopes, owner binding) so a process kill while the user is in the
 * external browser does not lose the session.
 *
 * Implementations MUST store the blob encrypted at rest. The blob contains PKCE
 * verifiers, so it must never be logged, traced or sent to analytics.
 */
interface OAuthPendingStateStore {
    /** Returns the stored blob or null when nothing is stored / storage is unavailable. */
    fun read(): String?

    /** Replaces the stored blob. Returns false when the write could not be confirmed. */
    fun write(blob: String): Boolean

    /** Removes the stored blob. */
    fun clear()
}

/** Plain value used by the codec; mirrors the registry's private entry. */
internal data class PersistedOAuthEntry(
    val state: String,
    val connectorId: String,
    val codeVerifier: String?,
    val requestedScopes: Set<String>,
    val ownerBinding: String?,
    val issuedAtMs: Long,
)

/**
 * Line-oriented codec. Deliberately avoids org.json so it behaves identically
 * in JVM unit tests and on-device. Every free-text field is Base64url encoded,
 * so no delimiter can appear inside a value.
 *
 * Format (one entry per line): v1|state|connector|verifier|scopes|owner|issuedAt
 * where `scopes` is a comma-separated list of Base64url items. An absent
 * optional field is encoded as `-` (never valid Base64url output of a
 * non-empty value, because the encoder never emits a bare `-` for non-empty
 * input except as part of longer text; empty strings are encoded as `~`).
 */
internal object OAuthPendingStateCodec {
    private const val VERSION = "v1"
    private const val ABSENT = "-"
    private const val EMPTY = "~"
    private val enc = Base64.getUrlEncoder().withoutPadding()
    private val dec = Base64.getUrlDecoder()

    fun encode(entries: Collection<PersistedOAuthEntry>): String =
        entries.joinToString("\n") { e ->
            listOf(
                VERSION,
                field(e.state),
                field(e.connectorId),
                optional(e.codeVerifier),
                e.requestedScopes.sorted().joinToString(",") { field(it) }.ifEmpty { EMPTY },
                optional(e.ownerBinding),
                e.issuedAtMs.toString(),
            ).joinToString("|")
        }

    /** Malformed lines are skipped, never thrown: corrupt state must not crash startup. */
    fun decode(blob: String?): List<PersistedOAuthEntry> {
        if (blob.isNullOrBlank()) return emptyList()
        return blob.lineSequence().mapNotNull { line -> runCatching { decodeLine(line) }.getOrNull() }.toList()
    }

    private fun decodeLine(line: String): PersistedOAuthEntry? {
        val parts = line.split("|")
        if (parts.size != 7 || parts[0] != VERSION) return null
        val state = unfield(parts[1]) ?: return null
        val connector = unfield(parts[2])?.takeIf(String::isNotBlank) ?: return null
        val scopes = if (parts[4] == EMPTY) emptySet() else parts[4].split(",").map { unfield(it) ?: return null }.toSet()
        val issuedAt = parts[6].toLongOrNull() ?: return null
        return PersistedOAuthEntry(
            state = state,
            connectorId = connector,
            codeVerifier = unoptional(parts[3]),
            requestedScopes = scopes,
            ownerBinding = unoptional(parts[5]),
            issuedAtMs = issuedAt,
        )
    }

    private fun field(value: String): String = if (value.isEmpty()) EMPTY else enc.encodeToString(value.toByteArray(Charsets.UTF_8))
    private fun unfield(value: String): String? =
        if (value == EMPTY) "" else runCatching { String(dec.decode(value), Charsets.UTF_8) }.getOrNull()
    private fun optional(value: String?): String = if (value == null) ABSENT else field(value)
    private fun unoptional(value: String): String? = if (value == ABSENT) null else unfield(value)
}
