package com.airi.assistant.agent.scheduler

import com.airi.assistant.agent.subagent.AgentEvent
import com.airi.assistant.agent.subagent.SubAgent
import com.airi.assistant.agent.subagent.SubAgentCapability
import com.airi.assistant.agent.subagent.SubAgentContext
import com.airi.assistant.agent.subagent.WriteApprovalRequired
import com.airi.assistant.agent.subagent.impl.ScheduledTaskAgent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduledTaskAgentTest {

    private class FakeAgent(
        id: String,
        permissions: List<String> = emptyList(),
        requiredTools: List<String> = emptyList(),
        private: Boolean = false,
        private val events: (SubAgentContext) -> List<AgentEvent>,
    ) : SubAgent, WriteApprovalRequired {
        var ran = false
        override val capability = SubAgentCapability(
            agentId = id, displayName = id, description = id, intentKeywords = emptyList(),
            requiredPermissions = permissions, requiredTools = requiredTools, accessesPrivateData = private,
        )
        override suspend fun canHandle(input: String, context: SubAgentContext) = true
        override fun execute(input: String, context: SubAgentContext): Flow<AgentEvent> = flow {
            ran = true
            events(context).forEach { emit(it) }
        }
        override fun requiresWriteApproval(input: String) = !input.startsWith("what")
    }

    private val calendar = listOf("READ", "WRITE")
    private fun productivity() = FakeAgent("productivity_agent", permissions = calendar, private = true) {
        listOf(AgentEvent.PartialResult("10:00 Standup", true), AgentEvent.Complete("Calendar Read handled.", 1))
    }

    private fun run(
        input: String,
        agents: List<SubAgent> = emptyList(),
        model: String? = "model answer",
        granted: List<String> = calendar,
        privacy: Int = SubAgentContext.PRIVACY_BALANCED,
        prompts: MutableList<String> = mutableListOf(),
    ): List<AgentEvent> = runBlocking {
        ScheduledTaskAgent(
            findAgent = { id -> agents.firstOrNull { it.capability.agentId == id } },
            localModel = { prompt, _ -> prompts += prompt; model },
            grantedCalendar = { granted },
        ).execute(input, SubAgentContext(sessionId = "s", userId = "u", privacyLevel = privacy)).toList()
    }

    private fun List<AgentEvent>.result() = filterIsInstance<AgentEvent.Complete>().singleOrNull()?.result
    private fun List<AgentEvent>.failure() = filterIsInstance<AgentEvent.Failed>().singleOrNull()?.reason

    @Test fun `the id saved by earlier builds resolves to the registered executor`() {
        assertEquals("scheduled_task_agent", ScheduledDispatchPolicy.resolveAgentId("productivity"))
        assertEquals("system", ScheduledDispatchPolicy.resolveAgentId("system"))
        assertEquals("coding_agent", ScheduledDispatchPolicy.resolveAgentId("coding_agent"))
    }

    @Test fun `free text never reaches the agent that would create a calendar event`() {
        val agent = productivity()
        listOf("Summarize the meeting culture in two lines", "Write a poem about tomorrow", "ذكرني بشرب الماء")
            .forEach { assertNull(it, ScheduledDispatchPolicy.toolAgentFor(it)) }
        assertEquals("model answer", run("Give me ideas for today", listOf(agent)).result())
        assertFalse(agent.ran)
    }

    @Test fun `a calendar question returns what was found`() {
        assertEquals("10:00 Standup", run("What's on my calendar today?", listOf(productivity())).result())
    }

    @Test fun `missing calendar permission fails without running the agent`() {
        val agent = productivity()
        val events = run("today's events", listOf(agent), granted = emptyList())
        assertTrue(events.failure()!!.contains("denied"))
        assertFalse(agent.ran)
    }

    @Test fun `maximum privacy still blocks private data`() {
        val agent = productivity()
        assertTrue(run("today's events", listOf(agent), privacy = 0).failure() != null)
        assertFalse(agent.ran)
    }

    @Test fun `work handed back to the llm is finished by the local model`() {
        val research = FakeAgent("research_agent", requiredTools = listOf("search_tool")) {
            listOf(AgentEvent.Delegate("llm_backend", "synthesise this"), AgentEvent.Complete("[placeholder]", 1))
        }
        val prompts = mutableListOf<String>()
        assertEquals("model answer", run("search for solar panels", listOf(research), prompts = prompts).result())
        assertEquals(listOf("synthesise this"), prompts)
    }

    @Test fun `no local model is a failure, never an empty success`() {
        val events = run("hello", model = null)
        assertTrue(events.failure()!!.contains("Local model not found"))
        assertNull(events.result())
    }

    @Test fun `only writes ask for approval`() {
        val agent = ScheduledTaskAgent({ productivity() }, { _, _ -> null }, { calendar })
        assertFalse(agent.requiresWriteApproval("summarize this"))
        assertFalse(agent.requiresWriteApproval("what's on my calendar"))
        assertTrue(agent.requiresWriteApproval("add a task buy milk"))
    }
}
