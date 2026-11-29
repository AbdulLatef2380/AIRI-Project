package com.airi.assistant.connector

/**
 * Pure decision: do the OAuth scopes the provider ACTUALLY granted cover what an
 * agent action requires? (P1-12)
 *
 * Contract:
 *  - `granted == null` means the provider/adapter does not expose granted
 *    scopes. That is "unknown", not "denied": coverage is [Unknown] and the
 *    caller must not block (blocking would break connectors that cannot report).
 *  - Comparison is case-insensitive and ignores the Microsoft Graph URL prefix.
 *  - Microsoft convention: `X.ReadWrite` also covers `X.Read` and `X.ReadBasic`.
 */
sealed interface ConnectorScopeCoverage {
    data object Covered : ConnectorScopeCoverage
    data object Unknown : ConnectorScopeCoverage
    data class Missing(val scopes: Set<String>) : ConnectorScopeCoverage

    companion object {
        private const val GRAPH_PREFIX = "https://graph.microsoft.com/"

        fun evaluate(required: Set<String>, granted: Set<String>?): ConnectorScopeCoverage {
            val needed = required.filter(String::isNotBlank)
            if (needed.isEmpty()) return Covered
            if (granted == null) return Unknown
            val have = granted.map(::normalize).toSet()
            val missing = needed.filterNot { covers(have, normalize(it)) }.toSortedSet()
            return if (missing.isEmpty()) Covered else Missing(missing)
        }

        private fun covers(have: Set<String>, need: String): Boolean {
            if (need in have) return true
            return when {
                need.endsWith(".readbasic") -> (need.removeSuffix(".readbasic") + ".read") in have ||
                    (need.removeSuffix(".readbasic") + ".readwrite") in have
                need.endsWith(".read") -> (need.removeSuffix(".read") + ".readwrite") in have
                else -> false
            }
        }

        private fun normalize(scope: String): String =
            scope.trim().lowercase().removePrefix(GRAPH_PREFIX.lowercase())
    }
}
