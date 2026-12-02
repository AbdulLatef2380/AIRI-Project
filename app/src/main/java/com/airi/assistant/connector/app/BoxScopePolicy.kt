package com.airi.assistant.connector.app

internal object BoxScopePolicy {
    fun accepts(grantedScopes: Set<String>, requiredScope: String): Boolean =
        requiredScope in grantedScopes
}
