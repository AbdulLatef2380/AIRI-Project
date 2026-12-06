package com.airi.assistant.accessibility.security

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Device-level contract for the Android/accessibility privacy-consent boundary. */
@RunWith(AndroidJUnit4::class)
class ScreenReadConsentInstrumentedTest {
    @After
    fun clearApprovers() {
        ScreenReadConsent.typedApprover = null
        ScreenReadConsent.approver = null
    }

    @Test
    fun safeFirstPartyLocalContextDoesNotNeedAVisibleConsentUi() = runBlocking {
        ScreenReadConsent.typedApprover = null
        val request = ScreenReadConsent.Request(
            packageName = "com.airi.assistant",
            firstPartyPackage = "com.airi.assistant",
            modelExposure = ScreenReadConsent.ModelExposure.LOCAL_ONLY,
            sensitivity = ScreenReadConsent.Sensitivity.NON_SENSITIVE,
        )
        assertTrue(ScreenReadConsent.request(request))
    }

    @Test
    fun externalOrCloudBoundReadFailsClosedWithoutTypedConsent() = runBlocking {
        ScreenReadConsent.typedApprover = null
        ScreenReadConsent.approver = null
        val request = ScreenReadConsent.Request(
            packageName = "com.example.notes",
            firstPartyPackage = "com.airi.assistant",
            modelExposure = ScreenReadConsent.ModelExposure.POSSIBLY_CLOUD,
            taskId = "task-device",
            runId = "run-device",
            stepId = "step-device",
            actionId = "read-screen-device",
        )
        assertFalse(ScreenReadConsent.request(request))
    }

    @Test
    fun typedConsentIsBoundToTheReadAndExplainsCloudExposure() = runBlocking {
        var seenTask = ""
        var seenAction = ""
        var explainedCloudExposure = false
        ScreenReadConsent.typedApprover = { request ->
            seenTask = request.taskId
            seenAction = request.actionId
            explainedCloudExposure = ScreenReadConsent.ConsentReason.CLOUD_MODEL_TRANSFER in request.consentReasons
            request.packageName == "com.example.notes" && request.runId == "run-device" && request.stepId == "step-device"
        }
        val accepted = ScreenReadConsent.request(
            ScreenReadConsent.Request(
                packageName = "com.example.notes",
                firstPartyPackage = "com.airi.assistant",
                modelExposure = ScreenReadConsent.ModelExposure.POSSIBLY_CLOUD,
                taskId = "task-device",
                runId = "run-device",
                stepId = "step-device",
                actionId = "read-screen-device",
            )
        )
        assertTrue(accepted)
        assertTrue(seenTask == "task-device")
        assertTrue(seenAction == "read-screen-device")
        assertTrue(explainedCloudExposure)
    }
}
