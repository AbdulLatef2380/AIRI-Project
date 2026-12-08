package com.airi.assistant.ui.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskInfoPanelTest {
    @Test
    fun metricsIgnoreEventsOwnedByAnotherExecution() {
        val events = listOf(
            ActivityEvent(
                message = "Opened page",
                executionId = "run-a",
                category = ActivityCategory.TOOL,
                machineTag = "page_viewed",
            ),
            ActivityEvent(
                message = "Ran command",
                executionId = "run-b",
                category = ActivityCategory.SANDBOX,
                machineTag = "command_executed",
            ),
        )

        val metrics = taskActivityMetrics(events, "run-a")

        assertEquals(1, metrics.pagesViewed)
        assertEquals(0, metrics.commandsExecuted)
        assertFalse(metrics.isEligible)
    }

    @Test
    fun metricsBecomeEligibleFromTwoDistinctSignalsNotDuplicateEvents() {
        val events = listOf(
            ActivityEvent("page-1", message = "Opened page", executionId = "run", category = ActivityCategory.TOOL, machineTag = "page_viewed"),
            ActivityEvent("page-2", message = "Opened page", executionId = "run", category = ActivityCategory.TOOL, machineTag = "page_viewed"),
            ActivityEvent("file-1", message = "File created", executionId = "run", category = ActivityCategory.TOOL, machineTag = "file_created"),
        )

        val metrics = taskActivityMetrics(events, "run")

        assertEquals(1, metrics.pagesViewed)
        assertEquals(1, metrics.filesCreated)
        assertEquals(2, metrics.satisfiedConditions)
        assertTrue(metrics.isEligible)
    }

    @Test
    fun missingExecutionIdCannotLeakGlobalActivityIntoTaskInfo() {
        val events = listOf(
            ActivityEvent(message = "Opened page", executionId = "run", category = ActivityCategory.TOOL, machineTag = "page_viewed"),
        )

        val metrics = taskActivityMetrics(events, null)

        assertEquals(0, metrics.satisfiedConditions)
        assertTrue(metrics.scopedEvents.isEmpty())
    }
}
