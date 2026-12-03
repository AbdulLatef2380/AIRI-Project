package com.airi.assistant.execution.cloud

import java.util.Base64

/**
 * Validates the raw Base64 payload carried by ExecutionRequest parts.
 *
 * The provider contracts receive canonical RFC 4648 text, not a data URL. The
 * round-trip check rejects malformed padding and non-canonical encodings while
 * decoding only the already-materialized payload once.
 */
internal object Base64PayloadValidator {
    private val canonicalPattern = Regex(
        "(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?"
    )

    fun isValid(value: String): Boolean {
        if (value.isEmpty() || value.length % 4 != 0 || !canonicalPattern.matches(value)) {
            return false
        }
        val decoded = decode(value) ?: return false
        return decoded.isNotEmpty() && Base64.getEncoder().encodeToString(decoded) == value
    }

    fun decode(value: String): ByteArray? =
        runCatching { Base64.getDecoder().decode(value) }.getOrNull()
}
