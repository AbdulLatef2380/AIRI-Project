package com.airi.assistant.domain.auth

import android.content.Context
import android.content.ContextWrapper
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AccountDeletionGateTest {
    @Test
    fun beginPersistsAndReusesRequestIdAfterRecreation() {
        val directory = temporaryDirectory()
        try {
            val first = AccountDeletionGate(TestContext(directory))
            val requestId = first.begin()

            val recreated = AccountDeletionGate(TestContext(directory))
            assertEquals(requestId, recreated.requestId)
            assertEquals(AccountDeletionGate.Phase.IN_PROGRESS, recreated.phase)
            assertTrue(recreated.isBlocked)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun releaseBeforeRemoteDeletionOnlyReleasesInProgressFence() {
        val directory = temporaryDirectory()
        try {
            val gate = AccountDeletionGate(TestContext(directory))
            val requestId = gate.begin()
            gate.releaseBeforeRemoteDeletion()
            assertEquals(AccountDeletionGate.Phase.IDLE, gate.phase)
            assertNotEquals(requestId, gate.requestId)

            gate.begin()
            gate.markRemoteConfirmed()
            gate.releaseBeforeRemoteDeletion()
            assertEquals(AccountDeletionGate.Phase.REMOTE_CONFIRMED, gate.phase)
            assertTrue(gate.isBlocked)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun markCompletedKeepsTheFenceAcrossRecreation() {
        val directory = temporaryDirectory()
        try {
            val gate = AccountDeletionGate(TestContext(directory))
            val requestId = gate.begin()
            gate.markCompleted()

            val recreated = AccountDeletionGate(TestContext(directory))
            assertEquals(AccountDeletionGate.Phase.COMPLETED, recreated.phase)
            assertEquals(requestId, recreated.requestId)
            assertTrue(recreated.isBlocked)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun temporaryDirectory(): File =
        createTempDir(prefix = "airi-deletion-gate-test-")

    private class TestContext(private val directory: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getNoBackupFilesDir(): File = directory
    }
}
