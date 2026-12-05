package com.airi.assistant.accessibility.security

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Device-level contract for the Android/accessibility consent boundary. */
@RunWith(AndroidJUnit4::class)
class ScreenReadConsentInstrumentedTest {
    @After
    fun clearApprovers() {
        ScreenReadConsent.typedApprover = null
        ScreenReadConsent.approver = null
    }

    @Test
    fun backgroundOrRecreatedUiCannotReadScreenWithoutTypedConsent() = runBlocking {
        ScreenReadConsent.typedApprover = null
        ScreenReadConsent.approver = null
        assertFalse(ScreenReadConsent.request("com.example.notes", taskId = "task-device"))
    }

    @Test
    fun typedConsentIsBoundToTheReadRequest() = runBlocking {
        var seenTask = ""
        var seenAction = ""
        ScreenReadConsent.typedApprover = { request ->
            seenTask = request.taskId
            seenAction = request.actionId
            request.packageName == "com.example.notes" &&
                request.taskId == "task-device" &&
                request.runId == "run-device" &&
                request.stepId == "step-device"
        }

        assertTrue(
            ScreenReadConsent.request(
                packageName = "com.example.notes",
                taskId = "task-device",
                runId = "run-device",
                stepId = "step-device",
                actionId = "read-screen-device",
            )
        )
        assertTrue(seenTask == "task-device")
        assertTrue(seenAction == "read-screen-device")
    }
}
