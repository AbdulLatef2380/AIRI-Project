package com.airi.assistant.integrations.google

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleRestorePolicyTest {
    private val scopes = setOf("calendar.readonly")

    @Test
    fun healthyConnectedSurfaceWithMatchingLiveSessionIsKept() {
        assertTrue(GoogleRestorePolicy.shouldKeepHealthyState(true, true, scopes, scopes))
    }

    @Test
    fun anythingLessThanAFullyHealthyMatchingSurfaceIsNotKept() {
        assertFalse(GoogleRestorePolicy.shouldKeepHealthyState(false, true, scopes, scopes))
        assertFalse(GoogleRestorePolicy.shouldKeepHealthyState(true, false, scopes, scopes))
        assertFalse(GoogleRestorePolicy.shouldKeepHealthyState(true, true, null, scopes))
        assertFalse(GoogleRestorePolicy.shouldKeepHealthyState(true, true, setOf("other"), scopes))
        assertFalse(GoogleRestorePolicy.shouldKeepHealthyState(true, true, emptySet(), emptySet()))
    }
}
