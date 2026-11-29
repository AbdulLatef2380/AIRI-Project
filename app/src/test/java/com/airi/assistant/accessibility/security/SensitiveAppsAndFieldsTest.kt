package com.airi.assistant.accessibility.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveAppsAndFieldsTest {
    @Test fun segmentBoundaryAvoidsOverBlocking() {
        assertTrue(SensitiveApps.isReadDenied("com.sab"))
        assertTrue(SensitiveApps.isReadDenied("com.sab.mobile"))
        assertFalse(SensitiveApps.isReadDenied("com.sabah.news"))
        assertFalse(SensitiveApps.isReadDenied("com.allyoucanread.app"))
        assertTrue(SensitiveApps.isReadDenied("com.ally.mobile"))
    }

    @Test fun unlistedBanksAndWalletsAreCaughtBySegmentTerms() {
        assertTrue(SensitiveApps.isActionDenied("eg.com.localbank.mobile"))
        assertTrue(SensitiveApps.isActionDenied("ae.example.wallet"))
        assertFalse(SensitiveApps.isActionDenied("com.example.notes"))
    }

    @Test fun readAndActionListsAreUnifiedButKeepTheirOwnExtras() {
        assertTrue(SensitiveApps.isReadDenied("com.google.android.inputmethod.latin"))
        assertFalse(SensitiveApps.isActionDenied("com.google.android.inputmethod.latin"))
        assertTrue(SensitiveApps.isActionDenied("com.android.settings.intelligence"))
        assertTrue(SensitiveApps.isActionDenied("com.chase.sig.android"))
        assertTrue(SensitiveApps.isReadDenied("keepass2android.keepass2android"))
    }

    @Test fun sensitiveFieldsNeedApprovalInEveryLanguage() {
        assertTrue(SensitiveFieldPolicy.isSensitive("Recipient address"))
        assertTrue(SensitiveFieldPolicy.isSensitive("com.bank:id/amount_input"))
        assertTrue(SensitiveFieldPolicy.isSensitive("المبلغ"))
        assertTrue(SensitiveFieldPolicy.isSensitive("رقم الحساب"))
        assertTrue(SensitiveFieldPolicy.isSensitive("Importe a enviar"))
        assertTrue(SensitiveFieldPolicy.isSensitive("收款账户"))
    }

    @Test fun ordinaryFieldsAreNotFlagged() {
        assertFalse(SensitiveFieldPolicy.isSensitive("Search"))
        assertFalse(SensitiveFieldPolicy.isSensitive("Note title"))
        assertFalse(SensitiveFieldPolicy.isSensitive(""))
        assertFalse(SensitiveFieldPolicy.isSensitive("اكتب رسالتك"))
    }
}
