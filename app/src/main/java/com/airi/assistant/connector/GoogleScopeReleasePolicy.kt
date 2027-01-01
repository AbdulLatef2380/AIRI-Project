package com.airi.assistant.connector

/**
 * P5 item 27 - written product decision for the first Google wave.
 *
 * Wave 1 ships only scopes that do not need Google's restricted-scope verification / annual
 * security assessment. Gmail and Drive metadata are RESTRICTED (see plan section 4), so in release
 * builds those two surfaces are shown as "pending Google review". Nothing is deleted: the catalog
 * entries, adapters, scope constants and tools stay in place, and debug builds keep working so the
 * code stays testable. Enabling a surface later means changing this table, nothing else.
 *
 * Classification honesty: only RESTRICTED for gmail.readonly and drive.metadata.readonly is taken
 * from the audited plan. The other scopes are [Classification.UNVERIFIED]: their sensitivity must
 * be read from the Cloud Console "Data Access" page before launch. `scripts/google_scope_release_gate.py`
 * fails the release workflow until `docs/p5/google-scope-classification.json` records that check.
 */
object GoogleScopeReleasePolicy {
    enum class Classification { NON_SENSITIVE, SENSITIVE, RESTRICTED, UNVERIFIED }

    /** Classification known from the audited documentation. Everything else is UNVERIFIED. */
    private val documented: Map<String, Classification> = mapOf(
        ConnectorProviderScopes.GOOGLE_GMAIL_READONLY to Classification.RESTRICTED,
        ConnectorProviderScopes.GOOGLE_DRIVE_METADATA_READONLY to Classification.RESTRICTED,
    )

    fun classify(scope: String): Classification = documented[scope] ?: Classification.UNVERIFIED

    /** Message shown to the user instead of a setup path. */
    const val PENDING_REVIEW_MESSAGE = "Pending Google review. This connection is not available yet."

    fun isRestricted(scope: String): Boolean = classify(scope) == Classification.RESTRICTED

    /** True when [surfaceId] (a Google catalog surface) may start authorization in this build. */
    private val awaitingReview = setOf(
        "google_meet", "google_slides", "google_forms", "google_youtube", "google_analytics", "google_search_console", "google_classroom",
    )

    fun surfaceEnabled(surfaceId: String, debugBuild: Boolean): Boolean {
        if (debugBuild) return true
        if (surfaceId in awaitingReview) return false
        val scopes = com.airi.assistant.integrations.google.GoogleDataScopes.scopesForSurface(surfaceId)
        return scopes.none(::isRestricted)
    }

    /** Null when enabled; otherwise the honest reason. */
    fun blockedReason(surfaceId: String, debugBuild: Boolean): String? =
        if (surfaceEnabled(surfaceId, debugBuild)) null else PENDING_REVIEW_MESSAGE

    /** Surfaces that are off in release because of restricted scopes. */
    fun pendingSurfaces(): Set<String> =
        com.airi.assistant.integrations.google.GoogleDataScopes.surfaceIds
            .filterNot { surfaceEnabled(it, debugBuild = false) }
            .toSet()
}
