package com.airi.assistant.accessibility.security

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAllowlistTest {

    private class FakeStore(override var mode: AppAllowlist.Mode = AppAllowlist.Mode.ASK_FIRST) : AppAllowlist.Store {
        val allowed = mutableSetOf<String>()
        val blocked = mutableSetOf<String>()
        override fun isUserAllowed(packageName: String) = packageName.lowercase() in allowed
        override fun isUserBlocked(packageName: String) = packageName.lowercase() in blocked
        override fun allow(packageName: String) { blocked -= packageName; allowed += packageName }
        override fun block(packageName: String) { allowed -= packageName; blocked += packageName }
    }

    @After fun reset() {
        AppAllowlist.store = null
        AppAccessConsent.approver = null
    }

    @Test fun layerIsInactiveWithoutAStore() {
        AppAllowlist.store = null
        assertEquals(AppAllowlist.Verdict.ALLOWED, AppAllowlist.verdictFor("com.example.anything"))
    }

    @Test fun defaultsAreAllowedAndUnknownAppsAskFirst() {
        AppAllowlist.store = FakeStore()
        assertEquals(AppAllowlist.Verdict.ALLOWED, AppAllowlist.verdictFor("com.android.chrome"))
        assertEquals(AppAllowlist.Verdict.ALLOWED, AppAllowlist.verdictFor("com.android.chrome.beta"))
        assertEquals(AppAllowlist.Verdict.UNKNOWN, AppAllowlist.verdictFor("com.android.chromeos"))
        assertEquals(AppAllowlist.Verdict.UNKNOWN, AppAllowlist.verdictFor("com.whatsapp"))
        assertEquals(AppAllowlist.Verdict.UNKNOWN, AppAllowlist.verdictFor(""))
    }

    @Test fun openModeAllowsUnknownAppsButNotBlockedOnes() {
        val store = FakeStore(AppAllowlist.Mode.OPEN).also { AppAllowlist.store = it }
        assertEquals(AppAllowlist.Verdict.ALLOWED, AppAllowlist.verdictFor("com.whatsapp"))
        store.block("com.whatsapp")
        assertEquals(AppAllowlist.Verdict.BLOCKED, AppAllowlist.verdictFor("com.whatsapp"))
    }

    @Test fun userBlockBeatsDefaultsAndUserAllow() {
        val store = FakeStore().also { AppAllowlist.store = it }
        store.block("com.android.chrome")
        assertEquals(AppAllowlist.Verdict.BLOCKED, AppAllowlist.verdictFor("com.android.chrome"))
        store.allow("com.android.chrome")
        assertEquals(AppAllowlist.Verdict.ALLOWED, AppAllowlist.verdictFor("com.android.chrome"))
        store.allow("com.whatsapp")
        assertEquals(AppAllowlist.Verdict.ALLOWED, AppAllowlist.verdictFor("COM.WhatsApp"))
    }

    @Test fun gatewayRefusesUnknownAndBlockedAppsWithAClearReason() {
        val store = FakeStore().also { AppAllowlist.store = it }
        val unknown = AccessibilityActionGateway.authorize("com.whatsapp", "read_screen")
        assertTrue(unknown is AccessibilityActionGateway.Decision.Denied)
        assertTrue((unknown as AccessibilityActionGateway.Decision.Denied).reason.contains("com.whatsapp"))

        assertEquals(
            AccessibilityActionGateway.Decision.Allowed,
            AccessibilityActionGateway.authorize("com.android.chrome", "read_screen"),
        )
        store.block("com.android.chrome")
        assertTrue(AccessibilityActionGateway.authorize("com.android.chrome", "read_screen") is AccessibilityActionGateway.Decision.Denied)
    }

    @Test fun userAllowNeverUnlocksProtectedApps() {
        val store = FakeStore(AppAllowlist.Mode.OPEN).also { AppAllowlist.store = it }
        store.allow("com.chase.sig.android")
        store.allow("com.stcpay.app")
        assertTrue(AccessibilityActionGateway.authorize("com.chase.sig.android", "read_screen") is AccessibilityActionGateway.Decision.Denied)
        assertTrue(AccessibilityActionGateway.authorize("com.stcpay.app", "read_screen") is AccessibilityActionGateway.Decision.Denied)
    }

    @Test fun regionalBanksAndPaymentAppsAreProtected() {
        assertTrue(SensitiveApps.isActionDenied("eg.banquemisr.mobile"))
        assertTrue(SensitiveApps.isActionDenied("com.stcpay.app"))
        assertTrue(SensitiveApps.isReadDenied("tr.com.example.banka"))
        assertFalse(SensitiveApps.isActionDenied("com.example.display"))
        assertFalse(SensitiveApps.isActionDenied("com.google.android.apps.maps"))
    }

    @Test fun firstUseApprovalIsStoredAndRefusalIsNot() = runBlocking {
        val store = FakeStore().also { AppAllowlist.store = it }
        AppAccessConsent.approver = { true }
        assertTrue(AppAccessConsent.ensure("com.whatsapp"))
        assertTrue(store.isUserAllowed("com.whatsapp"))

        AppAccessConsent.approver = { false }
        assertFalse(AppAccessConsent.ensure("org.telegram.messenger"))
        assertFalse(store.isUserAllowed("org.telegram.messenger"))
        assertFalse(store.isUserBlocked("org.telegram.messenger"))
    }

    @Test fun approvalIsNeverRequestedForProtectedBlockedOrWithoutAUi() = runBlocking {
        val store = FakeStore().also { AppAllowlist.store = it }
        var asked = 0
        AppAccessConsent.approver = { asked++; true }
        assertFalse(AppAccessConsent.ensure("com.chase.sig.android"))
        store.block("com.whatsapp")
        assertFalse(AppAccessConsent.ensure("com.whatsapp"))
        assertFalse(AppAccessConsent.ensure("unknown"))
        assertEquals(0, asked)

        AppAccessConsent.approver = null
        assertFalse(AppAccessConsent.ensure("org.telegram.messenger"))
    }
}
