package com.airi.assistant.agent.loop

import com.airi.assistant.agent.durable.DurableTask
import com.airi.assistant.agent.durable.DurableTaskStatus
import com.airi.assistant.agent.durable.TaskPlanStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopTaskRuntimeTest {
    @Test
    fun productionTaskRuntimeCreatesAndClaimsDurableRunFromSupportedToolEntryPoint() {
        val store = FakeTaskStore()
        val runtime = AgentLoopTaskRuntime(
            durableTaskManager = store,
            projectId = "project-1",
            sourceSessionId = "session-1",
            sourceMessageId = 42L,
        )

        val context = runtime.createFor(AgentLoopTaskRuntime.WRITE_FILE)

        assertNotNull(context)
        assertTrue(runtime.ownsRunningStep(context!!))
        val persisted = store.getTask(context.taskId)!!
        assertEquals(DurableTaskStatus.RUNNING, persisted.status)
        assertEquals(context.runId, persisted.currentRunId)
        assertEquals(context.stepId, persisted.currentStepId)
        assertEquals(42L, persisted.sourceMessageId)
        assertEquals("project-1", persisted.projectId)
        assertEquals("session-1", context.sourceSessionId)
    }

    @Test
    fun failedBeginRunMarksRegisteredTaskFailedInsteadOfLeavingQueuedOwner() {
        val store = FakeTaskStore(beginRunSucceeds = false)
        val runtime = AgentLoopTaskRuntime(
            durableTaskManager = store,
            projectId = "project-1",
            sourceSessionId = "session-1",
        )

        assertEquals(null, runtime.createFor(AgentLoopTaskRuntime.WRITE_FILE))
        assertEquals(1, store.markFailedCalls)
        assertEquals(DurableTaskStatus.FAILED, store.tasks.values.single().status)
    }

    private class FakeTaskStore(private val beginRunSucceeds: Boolean = true) : AgentLoopTaskStore {
        val tasks = mutableMapOf<String, DurableTask>()
        var markFailedCalls = 0
        override fun registerInProcess(task: DurableTask): String {
            tasks[task.id] = task
            return task.id
        }
        override fun beginRun(taskId: String, runId: String, stepId: String?): Boolean {
            if (!beginRunSucceeds) return false
            val current = tasks[taskId] ?: return false
            if (current.status != DurableTaskStatus.QUEUED) return false
            tasks[taskId] = current.beginRun(runId = runId, stepId = stepId)
            return true
        }
        override fun getTask(taskId: String): DurableTask? = tasks[taskId]
        override fun markFailed(taskId: String, reason: String) {
            markFailedCalls++
            tasks[taskId]?.let { tasks[taskId] = it.fail(reason) }
        }
    }
}
