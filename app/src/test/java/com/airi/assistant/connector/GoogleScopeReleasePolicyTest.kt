package com.airi.assistant.connector

import com.airi.assistant.integrations.google.GoogleDataScopes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleScopeReleasePolicyTest {
    @Test
    fun gmail_and_drive_metadata_are_pending_review_in_release() {
        assertFalse(GoogleScopeReleasePolicy.surfaceEnabled("google_gmail", debugBuild = false))
        assertFalse(GoogleScopeReleasePolicy.surfaceEnabled("google_drive", debugBuild = false))
        assertNotNull(GoogleScopeReleasePolicy.blockedReason("google_gmail", debugBuild = false))
        assertEquals(setOf("google_gmail", "google_drive", "google_meet", "google_slides", "google_forms", "google_youtube", "google_analytics", "google_search_console", "google_classroom"), GoogleScopeReleasePolicy.pendingSurfaces())
    }

    @Test
    fun first_wave_surfaces_stay_enabled() {
        listOf("google_calendar", "google_docs", "google_sheets", "google_tasks", "google_contacts").forEach {
            assertTrue(it, GoogleScopeReleasePolicy.surfaceEnabled(it, debugBuild = false))
            assertNull(GoogleScopeReleasePolicy.blockedReason(it, debugBuild = false))
        }
    }

    @Test
    fun debug_builds_keep_every_surface_so_nothing_is_destroyed() {
        GoogleDataScopes.surfaceIds.forEach { assertTrue(it, GoogleScopeReleasePolicy.surfaceEnabled(it, debugBuild = true)) }
    }

    @Test
    fun only_documented_scopes_are_classified_everything_else_is_unverified() {
        assertEquals(GoogleScopeReleasePolicy.Classification.RESTRICTED, GoogleScopeReleasePolicy.classify(ConnectorProviderScopes.GOOGLE_GMAIL_READONLY))
        assertEquals(GoogleScopeReleasePolicy.Classification.UNVERIFIED, GoogleScopeReleasePolicy.classify(ConnectorProviderScopes.GOOGLE_DOCS_READONLY))
        assertEquals(GoogleScopeReleasePolicy.Classification.UNVERIFIED, GoogleScopeReleasePolicy.classify(ConnectorProviderScopes.GOOGLE_DRIVE_FILE))
    }

    @Test
    fun release_authorization_is_unavailable_for_pending_surfaces_without_removing_them() {
        assertFalse(ConnectorRolloutRegistry.isAuthorizationAvailable("google_gmail", debugBuild = false))
        assertFalse(ConnectorRolloutRegistry.isAuthorizationAvailable("google_drive", debugBuild = false))
        assertNotNull(OfficialConnectorCatalog.get("google_gmail"))
        assertNotNull(OfficialConnectorCatalog.get("google_drive"))
    }
}
