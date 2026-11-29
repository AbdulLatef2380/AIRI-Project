package com.airi.assistant.connector.oauth.broker

import java.security.MessageDigest

/**
 * Canonical HPKE `info` that binds a sealed Broker result to ONE operation, user, provider and
 * connection. Must stay byte-identical to functions/broker/canonical.js; both test suites pin
 * the same expected string.
 */
object BrokerCanonical {
    private val SAFE = Regex("^[A-Za-z0-9_.:@-]{1,128}$")

    fun sealInfo(
        kind: String,
        uid: String,
        provider: String,
        connectionId: String,
        operationId: String,
        fingerprint: String,
    ): ByteArray {
        val fields = listOf(kind, uid, provider, connectionId, operationId, fingerprint)
        require(fields.all { SAFE.matches(it) }) { "canonical_field_invalid" }
        return ("AIRI-BROKER-RESULT-v1|" + fields.joinToString("|") { "${it.length}:$it" }).toByteArray(Charsets.UTF_8)
    }

    /** SHA-256 hex of the secret the request carries (code or refresh token). Never logged. */
    fun fingerprint(secret: String): String =
        MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
