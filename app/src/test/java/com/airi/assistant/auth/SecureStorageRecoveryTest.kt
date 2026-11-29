package com.airi.assistant.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import javax.crypto.AEADBadTagException

class SecureStorageRecoveryTest {
    @Test
    fun badTagIsUnrecoverable() {
        assertTrue(SecureStorage.isUnrecoverableKeyOrFileError(AEADBadTagException("tag")))
    }

    @Test
    fun wrappedInvalidKeyIsUnrecoverable() {
        val wrapped = RuntimeException("init", GeneralSecurityException("x", InvalidKeyException("key gone")))
        assertTrue(SecureStorage.isUnrecoverableKeyOrFileError(wrapped))
    }

    @Test
    fun transientFailureNeverTriggersDeletion() {
        assertFalse(SecureStorage.isUnrecoverableKeyOrFileError(IllegalStateException("device locked")))
        assertFalse(SecureStorage.isUnrecoverableKeyOrFileError(RuntimeException("io", java.io.IOException("busy"))))
    }
}
