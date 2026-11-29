package com.airi.assistant.agent.execution.command

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NodeApprovalBindingTest {
    @After fun reset() = NodeApprovalBinding.clear()

    private fun fp(viewId: String, text: String) =
        NodeApprovalBinding.fingerprint("com.shop", viewId, text, null, "android.widget.Button")

    @Test fun sameElementMatchesOnceAndIsConsumed() {
        val a = fp("id/send", "Send")
        NodeApprovalBinding.remember(a, nowMs = 1_000)
        assertEquals(NodeApprovalBinding.Verdict.MATCH, NodeApprovalBinding.verify(a, nowMs = 2_000))
        assertEquals(NodeApprovalBinding.Verdict.NO_RECORD, NodeApprovalBinding.verify(a, nowMs = 3_000))
    }

    @Test fun differentElementIsRejected() {
        NodeApprovalBinding.remember(fp("id/send", "Send"), nowMs = 0)
        assertEquals(NodeApprovalBinding.Verdict.MISMATCH, NodeApprovalBinding.verify(fp("id/delete", "Send"), nowMs = 1))
    }

    @Test fun expiredApprovalIsRejected() {
        val a = fp("id/send", "Send")
        NodeApprovalBinding.remember(a, nowMs = 0)
        assertEquals(
            NodeApprovalBinding.Verdict.MISMATCH,
            NodeApprovalBinding.verify(a, nowMs = NodeApprovalBinding.TTL_MS + 1)
        )
    }

    @Test fun noRecordKeepsLegacyBehaviour() {
        assertEquals(NodeApprovalBinding.Verdict.NO_RECORD, NodeApprovalBinding.verify(fp("id/x", "Pay")))
    }

    @Test fun fingerprintDependsOnAllFields() {
        assertNotEquals(fp("id/a", "Send"), fp("id/b", "Send"))
        assertNotEquals(fp("id/a", "Send"), fp("id/a", "Delete"))
    }
}
