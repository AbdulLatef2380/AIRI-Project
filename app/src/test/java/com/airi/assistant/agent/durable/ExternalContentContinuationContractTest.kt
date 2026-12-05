package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalContentContinuationContractTest {
    private val hash = "a".repeat(64)
    private val hash2 = "b".repeat(64)

    @Test
    fun terminalAndFileDescriptorsPersistHashesOnly() {
        val terminal = ResumableTerminalAction("terminal_execute", hash, "terminal-1")
        val file = ResumableFileWrite("write_file", hash, hash2, overwrite = true, idempotencyKey = "file-1")
        assertTrue(terminal.isSafeToPersist())
        assertTrue(file.isSafeToPersist())
        val continuation = ApprovalContinuation("c", "a", taskId = "t", missionId = "m", runId = "r", stepId = "s", terminalAction = terminal, expiresAtMs = 10_000)
        assertTrue(continuation.isSafeToPersist())
        assertFalse(continuation.toString().contains("raw"))
    }

    @Test
    fun expiryAndClaimOnceAreFailClosed() {
        val c = ApprovalContinuation("c", "a", taskId = "t", missionId = "m", runId = "r", stepId = "s", terminalAction = ResumableTerminalAction("terminal_execute", hash, "i"), expiresAtMs = 10_000)
        assertNull(c.claim(10_000))
        val claimed = c.claim(9_999)!!
        assertEquals(ApprovalContinuationStatus.CLAIMED, claimed.status)
        assertNull(claimed.claim(9_999))
    }

    @Test
    fun deviceActionDescriptorIsHashOnlyExpiringAndSingleUseAcrossResume() {
        val device = ResumableDeviceAction(
            toolName = "tap",
            packageName = "com.example.app",
            targetFingerprint = hash,
            argumentsHash = hash2,
            idempotencyKey = "device-action-1",
        )
        val pending = ApprovalContinuation(
            id = "device-continuation-1",
            approvalId = "device-approval-1",
            taskId = "task-1",
            missionId = "mission-1",
            projectId = "project-1",
            runId = "run-1",
            stepId = "step-1",
            deviceAction = device,
            expiresAtMs = 10_000L,
        )

        assertTrue(device.isSafeToPersist())
        assertTrue(pending.isSafeToPersist())
        assertFalse(pending.toString().contains("password"))
        assertNull(pending.claim(nowMs = 10_000L))

        val claimed = pending.claim(nowMs = 9_999L)!!
        assertEquals(ApprovalContinuationStatus.CLAIMED, claimed.status)
        assertEquals(null, claimed.claim(nowMs = 9_999L))
        val completed = claimed.complete("device action completed", nowMs = 10_000L)!!
        assertEquals(ApprovalContinuationStatus.COMPLETED, completed.status)
        assertNull(completed.claim(nowMs = 9_999L))
    }

    @Test
    fun hybridDescriptorAndInvalidHashFailClosed() {
        val terminal = ResumableTerminalAction("terminal_execute", hash, "terminal-1")
        val file = ResumableFileWrite("write_file", hash, hash2, false, "file-1")
        val hybrid = ApprovalContinuation("c", "a", runId = "r", stepId = "s", terminalAction = terminal, fileWrite = file, expiresAtMs = 10_000)
        assertFalse(hybrid.isSafeToPersist())
        assertFalse(ResumableTerminalAction("terminal_execute", "not-a-hash", "i").isSafeToPersist())
    }

    @Test
    fun descriptorBindingMismatchIsNotEquivalent() {
        val first = ResumableFileWrite("write_file", hash, hash2, false, "file-1")
        val changed = first.copy(contentHash = "c".repeat(64))
        assertFalse(first == changed)
        assertEquals("file-1", first.idempotencyKey)
    }
}
