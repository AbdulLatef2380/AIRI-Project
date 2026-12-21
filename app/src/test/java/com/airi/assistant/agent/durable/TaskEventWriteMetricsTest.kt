package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskEventWriteMetricsTest {
    @Test fun rejectionsAreCountedUnderStableNames() {
        val metrics = TaskEventWriteMetrics()
        metrics.rejected("unknown_task_id", "e1")
        metrics.rejected("unknown_task_id", "e2")
        metrics.rejected("invalid:missing_run_id", "e3")
        metrics.rejected("event_id_conflict", "e4")
        metrics.rejected("invalid_parent_reference", null)
        metrics.record("inserted")
        assertEquals(2L, metrics.count("rejected_unknown_task_id"))
        assertEquals(1L, metrics.count("rejected_invalid"))
        assertEquals(1L, metrics.count("rejected_event_id_conflict"))
        assertEquals(1L, metrics.count("rejected_invalid_parent_reference"))
        assertEquals(5L, metrics.totalRejected())
        assertEquals(1L, metrics.count("inserted"))
        assertTrue(metrics.lastRejectionSample()!!.startsWith("rejected_invalid_parent_reference"))
    }
}
