package com.airi.assistant.agent.durable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DurableTaskProviderPauseTest {
    private fun runningTask(): DurableTask = DurableTask(
        id = "task-1",
        title = "provider task",
        description = "test",
        agentId = "agent-loop",
        input = "same request",
        plan = listOf(TaskPlanStep(id = "step-1", title = "run")),
    ).beginRun(runId = "run-1", stepId = "step-1", nowMs = 10L).updateStep(
        stepId = "step-1",
        checkpointData = DurableExecutionCheckpointCodec.encode(DurableExecutionCheckpoint(1, "step-1", true, "provider-retry-cursor")),
        nowMs = 15L,
    )

    @Test
    fun permanentProviderFailurePausesAndCanResumeOnANewRun() {
        val paused = assertNotNullValue(runningTask().pauseForProvider("openai", "gpt-x", "PROVIDER_CREDENTIALS", 20L))
        assertEquals(DurableTaskStatus.PAUSED_PROVIDER, paused.status)
        assertEquals(TaskPauseReason.PROVIDER, paused.pauseReason)
        assertEquals("openai", paused.providerPauseProviderId)
        assertEquals("gpt-x", paused.providerPauseModelId)
        assertEquals("PROVIDER_CREDENTIALS", paused.providerPauseCode)

        val resumed = paused.resume(runId = "run-2", providerId = "anthropic", modelId = "claude", nowMs = 30L)
        assertEquals("task-1", resumed.id)
        assertEquals(DurableTaskStatus.RUNNING, resumed.status)
        assertEquals("run-2", resumed.currentRunId)
        assertEquals(2, resumed.runs.size)
        assertNull(resumed.pauseReason)
        assertNull(resumed.providerPauseCode)
    }

    @Test
    fun providerPausedTaskCannotResumeWithoutChangingConfiguration() {
        val paused = assertNotNullValue(runningTask().pauseForProvider("openai", "gpt-x", "PROVIDER_CREDENTIALS"))
        val error = runCatching {
            paused.resume(runId = "run-2", providerId = "openai", modelId = "gpt-x")
        }.exceptionOrNull()
        assertNotNull(error)
    }

    @Test
    fun providerPauseRequiresRunningTaskAndSafeIdentity() {
        val queued = DurableTask(title = "t", description = "d", agentId = "a", input = "i")
        assertNull(queued.pauseForProvider("openai", "m", "UNAUTHORIZED"))
        assertNull(runningTask().pauseForProvider("", "m", "UNAUTHORIZED"))
        assertNull(runningTask().pauseForProvider("openai", "m", ""))
    }

    private fun <T : Any> assertNotNullValue(value: T?): T {
        assertNotNull(value)
        return requireNotNull(value)
    }
}
