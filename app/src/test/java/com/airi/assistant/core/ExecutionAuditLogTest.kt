package com.airi.assistant.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ExecutionAuditLogTest {
    @get:Rule val temp = TemporaryFolder()

    @After fun reset() = ExecutionAuditLog.resetForTests()

    private fun event(sequence: Long, summary: String, timestampMs: Long = System.currentTimeMillis()) = ExecutionTraceEvent(
        executionId = "exec", sequence = sequence, timestampMs = timestampMs,
        kind = ExecutionTraceKind.PLANNING, summary = summary,
    )

    @Test fun appendsIndependentHashChainedRecordsAndVerifies() {
        val file = temp.newFile("execution_audit.jsonl")
        ExecutionAuditLog.attach(file)
        assertEquals(ExecutionAuditLog.AppendResult.STORED, ExecutionAuditLog.append(event(1, "Plan")))
        assertEquals(ExecutionAuditLog.AppendResult.STORED, ExecutionAuditLog.append(event(2, "Next")))
        val verified = ExecutionAuditLog.verify()
        assertTrue(verified.valid)
        assertEquals(2, verified.records)
        assertTrue(!verified.tailHash.isNullOrBlank())
    }

    @Test fun wipeForAccountDeletionRemovesChainAndHeadMarker() {
        val file = temp.newFile("execution_audit.jsonl")
        ExecutionAuditLog.attach(file)
        assertEquals(ExecutionAuditLog.AppendResult.STORED, ExecutionAuditLog.append(event(1, "Plan")))
        val head = java.io.File(file.parentFile, "${file.name}.head")
        assertTrue(head.exists())

        assertTrue(ExecutionAuditLog.wipeForAccountDeletion())

        assertFalse(file.exists())
        assertFalse(head.exists())
        assertTrue(ExecutionAuditLog.verify().valid)
    }

    @Test fun detectsModificationOfAnEarlierRecord() {
        val file = temp.newFile("execution_audit.jsonl")
        ExecutionAuditLog.attach(file)
        assertEquals(ExecutionAuditLog.AppendResult.STORED, ExecutionAuditLog.append(event(1, "Plan")))
        assertEquals(ExecutionAuditLog.AppendResult.STORED, ExecutionAuditLog.append(event(2, "Next")))
        file.writeText(file.readText().replace("Plan", "Evil"))
        val verified = ExecutionAuditLog.verify()
        assertFalse(verified.valid)
        assertTrue(verified.failureCode == "hash_mismatch" || verified.failureCode == "previous_hash_mismatch")
        assertEquals(ExecutionAuditLog.AppendResult.CORRUPT_CHAIN, ExecutionAuditLog.append(event(3, "Refuse")))
    }

    @Test fun detectsTailTruncationUsingAuthenticatedHeadAnchor() {
        val file = temp.newFile("truncated_audit.jsonl")
        ExecutionAuditLog.attach(file)
        assertEquals(ExecutionAuditLog.AppendResult.STORED, ExecutionAuditLog.append(event(1, "First")))
        assertEquals(ExecutionAuditLog.AppendResult.STORED, ExecutionAuditLog.append(event(2, "Last")))
        file.writeText(file.readLines().dropLast(1).joinToString("\n") + "\n")
        val verified = ExecutionAuditLog.verify()
        assertFalse(verified.valid)
        assertEquals("audit_head_mismatch", verified.failureCode)
    }

    @Test fun retentionPruningLeavesAnExplicitVerifiableCheckpoint() {
        val file = temp.newFile("execution_audit.jsonl")
        ExecutionAuditLog.attach(file)
        ExecutionAuditLog.retentionPolicy = ExecutionAuditLog.RetentionPolicy(maxBytes = 4096, maxAgeMs = 86_400_000L)
        assertEquals(ExecutionAuditLog.AppendResult.STORED,
            ExecutionAuditLog.append(event(1, "Old but retained", System.currentTimeMillis() - 20_000L)))
        ExecutionAuditLog.retentionPolicy = ExecutionAuditLog.RetentionPolicy(maxBytes = 4096, maxAgeMs = 10_000L)
        assertEquals(ExecutionAuditLog.AppendResult.STORED, ExecutionAuditLog.append(event(2, "Current")))
        assertTrue(file.readText().contains("retention_checkpoint"))
        val verified = ExecutionAuditLog.verify()
        assertTrue(verified.valid)
        assertEquals(2, verified.records)
    }

    @Test fun concurrentWritersKeepEveryRecordAndAValidChain() {
        val file = temp.newFile("concurrent_audit.jsonl")
        ExecutionAuditLog.attach(file)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val futures = (1L..80L).map { n -> pool.submit<ExecutionAuditLog.AppendResult> {
                ExecutionAuditLog.append(event(n, "event-$n"))
            } }
            futures.forEach { assertEquals(ExecutionAuditLog.AppendResult.STORED, it.get(10, TimeUnit.SECONDS)) }
            val verified = ExecutionAuditLog.verify()
            assertTrue(verified.valid)
            assertEquals(80, verified.records)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun queuedGovernanceAuditPersistsToIndependentStream() {
        val file = temp.newFile("governance_audit.jsonl")
        ExecutionAuditLog.attach(file)
        ExecutionAuditLog.enqueueGovernance(ExecutionGovernanceAudit(
            type = GovernanceAuditType.APPROVAL_REQUESTED,
            decision = "REQUESTED",
            actorId = "agent",
            reasonCode = "explicit_consent_required",
            actionId = "approval-1",
            approvalId = "approval-1",
            scope = "CONNECTOR_ACTION",
        ))
        var attempts = 0
        while (file.length() == 0L && attempts++ < 100) {
            Thread.sleep(10L)
        }
        assertTrue(file.readText().contains("APPROVAL_REQUESTED"))
        assertTrue(ExecutionAuditLog.verify().valid)
    }
}
