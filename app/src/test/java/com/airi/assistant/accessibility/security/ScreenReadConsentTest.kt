package com.airi.assistant.accessibility.security

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenReadConsentTest {
    @After
    fun clearApprovers() {
        ScreenReadConsent.typedApprover = null
        ScreenReadConsent.approver = null
    }

    @Test
    fun missingApproverFailsClosed() = runBlocking {
        assertFalse(ScreenReadConsent.request("com.example.notes", taskId = "task-1"))
    }

    @Test
    fun typedApproverReceivesExactOwnershipAndPrivacyCoordinates() = runBlocking {
        var received: ScreenReadConsent.Request? = null
        ScreenReadConsent.typedApprover = { request ->
            received = request
            true
        }

        assertTrue(
            ScreenReadConsent.request(
                packageName = "com.example.notes",
                taskId = "task-1",
                runId = "run-1",
                stepId = "step-1",
                actionId = "read-screen-1",
                sessionId = "session-1",
            )
        )
        assertEquals("com.example.notes", received?.packageName)
        assertEquals("task-1", received?.taskId)
        assertEquals("run-1", received?.runId)
        assertEquals("step-1", received?.stepId)
        assertEquals("read-screen-1", received?.actionId)
        assertEquals("session-1", received?.sessionId)
    }

    @Test
    fun typedApproverHasPrecedenceOverLegacyApprover() = runBlocking {
        ScreenReadConsent.approver = { false }
        ScreenReadConsent.typedApprover = { true }
        assertTrue(ScreenReadConsent.request("com.example.notes"))
    }

    @Test
    fun approverFailureFailsClosedWithoutLeakingException() = runBlocking {
        ScreenReadConsent.typedApprover = { error("consent UI disappeared") }
        assertFalse(ScreenReadConsent.request("com.example.notes"))
    }
}
