package com.airi.assistant.agent.durable

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DurableTaskSchedulingPolicyTest {
    private fun task(id: String, priority: Int, queued: Long) = DurableTask(
        id = id, title = id, description = "", agentId = "test", input = "",
        priority = priority, queuedAtMs = queued
    )

    @Test fun priorityThenQueueAgeOrdersTasksFairly() {
        assertEquals(listOf("urgent", "older", "newer"), DurableTaskSchedulingPolicy.order(listOf(
            task("newer", 0, 20), task("urgent", 3, 50), task("older", 0, 10)
        )).map { it.id })
    }

    @Test fun concurrencyLimitRejectsStartsAtCap() {
        assertTrue(DurableTaskSchedulingPolicy.mayStart(1, DurableTaskSchedulingPolicy.CONCURRENCY_LIMIT))
        assertFalse(DurableTaskSchedulingPolicy.mayStart(2, DurableTaskSchedulingPolicy.CONCURRENCY_LIMIT))
    }

    @Test fun omittedPriorityInOldJsonDefaultsToNormal() {
        val json = Gson().toJson(task("old", 5, 1))
            .replace(",\"priority\":5", "")
            .replace(",\"resourceAccess\":\"WRITE\"", "")
        val decoded = DurableTaskJsonCodec().decode("[$json]").single()
        assertEquals(DurableTaskSchedulingPolicy.DEFAULT_PRIORITY, decoded.priority)
        assertEquals(TaskResourceAccess.WRITE, decoded.resourceAccess)
    }
}
