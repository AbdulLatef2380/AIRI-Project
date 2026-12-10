package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalResultContractTest {
    @Test
    fun infrastructureFailureIsNotUserDenial() {
        val result: ApprovalResult = ApprovalResult.Unavailable(
            reason = "device_approval_unavailable",
            recoverable = true,
        )

        assertTrue(result is ApprovalResult.Unavailable)
        assertFalse(result is ApprovalResult.Denied)
        assertEquals("device_approval_unavailable", (result as ApprovalResult.Unavailable).reason)
    }

    @Test
    fun pendingApprovalCarriesTheExactApprovalIdentity() {
        val result: ApprovalResult = ApprovalResult.Pending("approval-1")

        assertEquals("approval-1", (result as ApprovalResult.Pending).approvalId)
    }

    @Test
    fun explicitDenialRemainsDistinctFromExpiredAndFailed() {
        assertTrue(ApprovalResult.Denied("user_rejected") is ApprovalResult.Denied)
        assertTrue(ApprovalResult.Expired("approval-1") is ApprovalResult.Expired)
        assertTrue(ApprovalResult.Failed("continuation_failed") is ApprovalResult.Failed)
    }
}
