package com.airi.assistant.integrations.google

import android.app.PendingIntent
import com.airi.assistant.connector.ConnectorProviderScopes
import com.google.android.gms.common.api.Scope

/**
 * User-data authorization is intentionally distinct from sign-in identity.
 *
 * Google ID tokens authenticate the user to AIRI/Firebase. Google API calls
 * require a short-lived OAuth access token, issued only after the user grants
 * the scopes represented here. Tokens are never persisted by this contract;
 * Google Identity Services owns its local cache and expiry handling.
 */
sealed interface GoogleDataAuthorization {
    data object Authorized : GoogleDataAuthorization
    data class ConsentRequired(val pendingIntent: PendingIntent) : GoogleDataAuthorization
    data object Cancelled : GoogleDataAuthorization
    data object Unavailable : GoogleDataAuthorization
    data class Failed(val reason: GoogleSignInFailureReason) : GoogleDataAuthorization
}

/** Maps only the read-only action scopes currently allowed by the user's surface profiles. */
object GoogleDataScopes {
    private val scopesBySurface: Map<String, Set<String>> = mapOf(
        "google_gmail" to setOf(ConnectorProviderScopes.GOOGLE_GMAIL_READONLY),
        "google_calendar" to setOf(ConnectorProviderScopes.GOOGLE_CALENDAR_EVENTS_OWNED_READONLY),
        "google_drive" to setOf(ConnectorProviderScopes.GOOGLE_DRIVE_METADATA_READONLY),
        "google_docs" to setOf(ConnectorProviderScopes.GOOGLE_DOCS_READONLY),
        "google_sheets" to setOf(ConnectorProviderScopes.GOOGLE_SHEETS_READONLY),
        "google_contacts" to setOf(ConnectorProviderScopes.GOOGLE_CONTACTS_READONLY),
        "google_meet" to setOf(ConnectorProviderScopes.GOOGLE_MEET_READONLY),
        "google_slides" to setOf(ConnectorProviderScopes.GOOGLE_SLIDES_READONLY),
        "google_forms" to setOf(ConnectorProviderScopes.GOOGLE_FORMS_READONLY),
        "google_youtube" to setOf(ConnectorProviderScopes.GOOGLE_YOUTUBE_READONLY),
        "google_analytics" to setOf(ConnectorProviderScopes.GOOGLE_ANALYTICS_READONLY),
        "google_search_console" to setOf(ConnectorProviderScopes.GOOGLE_SEARCH_CONSOLE_READONLY),
        "google_classroom" to setOf(ConnectorProviderScopes.GOOGLE_CLASSROOM_READONLY),
        "google_tasks" to setOf(ConnectorProviderScopes.GOOGLE_TASKS_READONLY),
    )

    fun scopesForSurface(surfaceId: String): Set<String> = scopesBySurface[surfaceId].orEmpty()

    fun isValidSurfaceRequest(surfaceId: String, scopes: Set<String>): Boolean =
        scopes.isNotEmpty() && scopes.all { it in scopesForSurface(surfaceId) }

    val surfaceIds: Set<String> get() = scopesBySurface.keys

    fun fromActionScopes(scopes: Set<String>): List<Scope> = scopes
        .filter(String::isNotBlank)
        .distinct()
        .sorted()
        .map(::Scope)

    val knownReadOnlyScopes: Set<String> = setOf(
        ConnectorProviderScopes.GOOGLE_GMAIL_READONLY,
        ConnectorProviderScopes.GOOGLE_CALENDAR_EVENTS_OWNED_READONLY,
        ConnectorProviderScopes.GOOGLE_DRIVE_METADATA_READONLY,
        ConnectorProviderScopes.GOOGLE_DOCS_READONLY,
        ConnectorProviderScopes.GOOGLE_SHEETS_READONLY,
        ConnectorProviderScopes.GOOGLE_CONTACTS_READONLY,
        ConnectorProviderScopes.GOOGLE_MEET_READONLY,
        ConnectorProviderScopes.GOOGLE_SLIDES_READONLY,
        ConnectorProviderScopes.GOOGLE_FORMS_READONLY,
        ConnectorProviderScopes.GOOGLE_YOUTUBE_READONLY,
        ConnectorProviderScopes.GOOGLE_ANALYTICS_READONLY,
        ConnectorProviderScopes.GOOGLE_SEARCH_CONSOLE_READONLY,
        ConnectorProviderScopes.GOOGLE_CLASSROOM_READONLY,
        ConnectorProviderScopes.GOOGLE_TASKS_READONLY,
    )
}
