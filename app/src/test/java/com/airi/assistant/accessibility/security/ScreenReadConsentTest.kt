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
    fun sensitiveAppsRemainHardBlockedRegardlessOfApprover() = runBlocking {
        ScreenReadConsent.typedApprover = { true }
        val evaluation = ScreenReadConsent.evaluate(
            ScreenReadConsent.Request("com.example.mobilebanking", modelExposure = ScreenReadConsent.ModelExposure.LOCAL_ONLY)
        )
        assertFalse(evaluation.allowed)
        assertFalse(evaluation.requiresPrivacyConsent)
        assertFalse(ScreenReadConsent.request(ScreenReadConsent.Request("com.example.mobilebanking")))
    }

    @Test
    fun firstPartyLocalNonSensitiveReadNeedsNoPrivacyPrompt() = runBlocking {
        ScreenReadConsent.typedApprover = null
        val evaluation = ScreenReadConsent.evaluate(
            ScreenReadConsent.Request(
                packageName = "com.airi.assistant",
                firstPartyPackage = "com.airi.assistant",
                modelExposure = ScreenReadConsent.ModelExposure.LOCAL_ONLY,
                sensitivity = ScreenReadConsent.Sensitivity.NON_SENSITIVE,
            )
        )
        assertTrue(evaluation.allowed)
        assertFalse(evaluation.requiresPrivacyConsent)
        assertTrue(ScreenReadConsent.request(ScreenReadConsent.Request(
            packageName = "com.airi.assistant",
            firstPartyPackage = "com.airi.assistant",
            modelExposure = ScreenReadConsent.ModelExposure.LOCAL_ONLY,
            sensitivity = ScreenReadConsent.Sensitivity.NON_SENSITIVE,
        )))
    }

    @Test
    fun externalCloudReadRequestsPrivacyConsentAndExplainsReasons() = runBlocking {
        var received: ScreenReadConsent.Request? = null
        ScreenReadConsent.typedApprover = { request -> received = request; true }
        val request = ScreenReadConsent.Request(
            packageName = "com.example.notes",
            firstPartyPackage = "com.airi.assistant",
            modelExposure = ScreenReadConsent.ModelExposure.POSSIBLY_CLOUD,
            sensitivity = ScreenReadConsent.Sensitivity.SENSITIVE,
            taskId = "task-1", runId = "run-1", stepId = "step-1", actionId = "read-1", sessionId = "session-1",
        )
        assertTrue(ScreenReadConsent.request(request))
        assertEquals(setOf(
            ScreenReadConsent.ConsentReason.EXTERNAL_APP_SCREEN,
            ScreenReadConsent.ConsentReason.CLOUD_MODEL_TRANSFER,
            ScreenReadConsent.ConsentReason.SENSITIVE_CONTENT_DETECTED,
        ), received?.consentReasons)
        assertEquals("task-1", received?.taskId)
        assertEquals("read-1", received?.actionId)
    }

    @Test
    fun unknownSensitivityNeverBypassesConsentEvenForLocalFirstPartyRead() = runBlocking {
        ScreenReadConsent.typedApprover = null
        val evaluation = ScreenReadConsent.evaluate(
            ScreenReadConsent.Request(
                packageName = "com.airi.assistant",
                firstPartyPackage = "com.airi.assistant",
                modelExposure = ScreenReadConsent.ModelExposure.LOCAL_ONLY,
                sensitivity = ScreenReadConsent.Sensitivity.UNKNOWN,
            )
        )
        assertTrue(evaluation.allowed)
        assertTrue(evaluation.requiresPrivacyConsent)
        assertFalse(ScreenReadConsent.request(ScreenReadConsent.Request(
            packageName = "com.airi.assistant",
            firstPartyPackage = "com.airi.assistant",
            modelExposure = ScreenReadConsent.ModelExposure.LOCAL_ONLY,
            sensitivity = ScreenReadConsent.Sensitivity.UNKNOWN,
        )))
    }

    @Test
    fun legacyPackageOnlyApproverCannotAuthorizeTypedPrivacyConsent() = runBlocking {
        ScreenReadConsent.approver = { true }
        ScreenReadConsent.typedApprover = null
        assertFalse(ScreenReadConsent.request("com.example.notes"))
    }
}
