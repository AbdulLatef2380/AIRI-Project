package com.airi.assistant.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoginFeedbackPolicyTest {

    @Test
    fun cancelledGoogleResultRemainsAnExplicitCancellation() {
        assertEquals(
            LoginFeedback.GOOGLE_CANCELLED,
            LoginFeedbackPolicy.googleProviderResult(wasCancelled = true, hasIdToken = true),
        )
        assertEquals(
            LoginFeedback.GOOGLE_CANCELLED,
            LoginFeedbackPolicy.googleApiFailure(wasCancelled = true),
        )
    }

    @Test
    fun successfulGoogleResultRequiresAnIdToken() {
        assertEquals(
            LoginFeedback.GOOGLE_NO_ID_TOKEN,
            LoginFeedbackPolicy.googleProviderResult(wasCancelled = false, hasIdToken = false),
        )
        assertNull(LoginFeedbackPolicy.googleProviderResult(wasCancelled = false, hasIdToken = true))
    }

    @Test
    fun googleApiStatusCodesKeepConfigurationNetworkAndUnknownCausesDistinct() {
        assertEquals(
            LoginFeedback.GOOGLE_APP_MISCONFIGURED,
            LoginFeedbackPolicy.googleApiFailure(wasCancelled = false, statusCode = 10),
        )
        assertEquals(
            LoginFeedback.GOOGLE_NETWORK_FAILURE,
            LoginFeedbackPolicy.googleApiFailure(wasCancelled = false, statusCode = 7),
        )
        assertEquals(
            LoginFeedback.GOOGLE_NETWORK_FAILURE,
            LoginFeedbackPolicy.googleApiFailure(wasCancelled = false, statusCode = 15),
        )
        assertEquals(
            LoginFeedback.GOOGLE_UNKNOWN_FAILURE,
            LoginFeedbackPolicy.googleApiFailure(wasCancelled = false, statusCode = 8),
        )
        assertEquals(
            LoginFeedback.GOOGLE_UNKNOWN_FAILURE,
            LoginFeedbackPolicy.googleApiFailure(wasCancelled = false, statusCode = null),
        )
    }

    @Test
    fun googleAuthMessagesAreClassifiedWithoutExposingRawProviderText() {
        assertEquals(
            LoginFeedback.GOOGLE_PROVIDER_DISABLED,
            LoginFeedbackPolicy.googleAuthFailure("ERROR_OPERATION_NOT_ALLOWED: provider disabled"),
        )
        assertEquals(
            LoginFeedback.GOOGLE_FIREBASE_CONFIG_MISSING,
            LoginFeedbackPolicy.googleAuthFailure("FirebaseApp is not initialized"),
        )
        assertEquals(
            LoginFeedback.GOOGLE_APP_MISCONFIGURED,
            LoginFeedbackPolicy.googleAuthFailure("DEVELOPER_ERROR"),
        )
        assertEquals(
            LoginFeedback.GOOGLE_NETWORK_FAILURE,
            LoginFeedbackPolicy.googleAuthFailure("network request timed out"),
        )
    }

    @Test
    fun emailValidationHasSpecificUserSafeOutcomes() {
        assertEquals(
            LoginFeedback.EMAIL_REQUIRED,
            LoginFeedbackPolicy.emailValidation(email = "", password = "password"),
        )
        assertEquals(
            LoginFeedback.EMAIL_INVALID,
            LoginFeedbackPolicy.emailValidation(email = "airi", password = "password"),
        )
        assertEquals(
            LoginFeedback.PASSWORD_TOO_SHORT,
            LoginFeedbackPolicy.emailValidation(email = "airi@example.com", password = "12345"),
        )
        assertNull(LoginFeedbackPolicy.emailValidation(email = "airi@example.com", password = "123456"))
        assertEquals(
            LoginFeedback.NEW_PASSWORD_TOO_SHORT,
            LoginFeedbackPolicy.emailValidation("airi@example.com", "1234567", isNewAccount = true),
        )
        assertNull(LoginFeedbackPolicy.emailValidation("airi@example.com", "12345678", isNewAccount = true))
    }
}
