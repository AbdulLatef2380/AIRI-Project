package com.airi.assistant.connector.oauth.broker

import java.security.MessageDigest

/** Canonical HPKE info; project identity is server-issued and never inferred from local session ids. */
object BrokerCanonical {
    private val SAFE = Regex("^[A-Za-z0-9_.:@-]{1,128}$")

    fun sealInfo(
        kind: String,
        uid: String,
        serverProjectId: String,
        provider: String,
        connectionId: String,
        operationId: String,
        fingerprint: String,
    ): ByteArray {
        val fields = listOf(kind, uid, serverProjectId, provider, connectionId, operationId, fingerprint)
        require(fields.all { SAFE.matches(it) }) { "canonical_field_invalid" }
        return ("AIRI-BROKER-RESULT-v2|" + fields.joinToString("|") { "${it.length}:$it" }).toByteArray(Charsets.UTF_8)
    }

    /** SHA-256 hex of the secret the request carries (code or refresh token). Never logged. */
    fun fingerprint(secret: String): String =
        MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
