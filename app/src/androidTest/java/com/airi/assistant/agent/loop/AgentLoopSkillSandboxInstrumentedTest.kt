package com.airi.assistant.agent.loop

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.airi.assistant.ai.QueryType
import com.airi.assistant.ai.skills.AiriSkill
import com.airi.assistant.ai.skills.SkillApprovalGate
import com.airi.assistant.ai.skills.SkillApprovalRequest
import com.airi.assistant.ai.skills.SkillResult
import com.airi.assistant.ai.skills.SkillRoutingRegistry
import com.airi.assistant.ai.skills.SkillToolBridge
import com.airi.assistant.ai.skills.SkillToolDefinition
import com.airi.assistant.agent.loop.tool.ToolDispatcher
import com.airi.assistant.agent.loop.tool.ToolSchema
import com.airi.assistant.execution.AgentOrchestrator
import com.airi.assistant.execution.CompletionMetadata
import com.airi.assistant.execution.ExecOrigin
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.security.AgentSandbox
import com.airi.assistant.security.ExecutionFirewall
import com.airi.assistant.security.ScopedPermissionRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ArrayDeque

/** Real model-call-shaped integration coverage for skill sandbox admission. */
class AgentLoopSkillSandboxInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun readOnlySkillTravelsThroughSandboxDispatcherAndBridge() = runBlocking {
        val skill = RecordingSkill(dangerous = false)
        val fixture = fixture(skill)
        val result = fixture.loop(ScriptedOrchestrator(
            "{\"tool_call\":{\"name\":\"${fixture.schemas.single().name}\",\"args\":{}}}",
            "done",
        )).run(
            input = "run the skill",
            systemPrompt = "AIRI",
            tools = fixture.schemas,
            queryType = QueryType.UNKNOWN,
            requestedExecutionId = "skill-read-execution",
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
        assertEquals(1, skill.calls)
        assertTrue(result.toolsInvoked.contains(fixture.schemas.single().name))
    }

    @Test
    fun approvedDangerousSkillAlsoUsesSandboxRoute() = runBlocking {
        val skill = RecordingSkill(dangerous = true)
        val fixture = fixture(skill, approval = ApproveAllGate())
        val result = fixture.loop(ScriptedOrchestrator(
            "{\"tool_call\":{\"name\":\"${fixture.schemas.single().name}\",\"args\":{}}}",
            "done",
        )).run(
            input = "apply the skill",
            systemPrompt = "AIRI",
            tools = fixture.schemas,
            requestedExecutionId = "skill-dangerous-execution",
            executionContextFactory = AgentLoopExecutionContextFactory {
                AgentLoopExecutionContext("task-1", "mission-1", null, "run-1", "step-1", "agent_loop", "session-1")
            },
            onToken = {},
        )

        assertEquals(AgentLoop.TerminalState.SUCCESS, result.terminalState)
        assertEquals(1, skill.calls)
    }

    private fun fixture(skill: RecordingSkill, approval: SkillApprovalGate? = null): Fixture {
        val registry = object : SkillRoutingRegistry {
            override fun getRegisteredSkillsForRouting(): List<AiriSkill> = listOf(skill)
        }
        val bridge = SkillToolBridge(context, registry, approvalGate = approval)
        val permissions = ScopedPermissionRegistry().apply {
            grant("agent_loop", ScopedPermissionRegistry.AgentPermission.INVOKE_SKILL)
        }
        val firewall = ExecutionFirewall(permissions)
        return Fixture(
            // ToolDispatcher deliberately fails closed when its production firewall is absent.
            // Keep the instrumentation fixture on the same route as the app instead of
            // weakening that boundary just to make the test callable.
            dispatcher = ToolDispatcher(skillToolBridge = bridge, executionFirewall = firewall),
            sandbox = AgentSandbox(firewall, permissions),
            schemas = bridge.asToolSchemas(),
            appContext = context,
        )
    }

    private data class Fixture(
        val dispatcher: ToolDispatcher,
        val sandbox: AgentSandbox,
        val schemas: List<ToolSchema>,
        val appContext: Context,
    ) {
        fun loop(orchestrator: AgentOrchestrator) = AgentLoop(
            orchestrator = orchestrator,
            dispatcher = dispatcher,
            appContext = appContext,
            agentSandbox = sandbox,
        )
    }

    private class RecordingSkill(private val dangerous: Boolean) : AiriSkill {
        override val name = "recording"
        override val skillId = "recording"
        override val description = "instrumented test skill"
        override val toolDefinitions = listOf(
            SkillToolDefinition("recording", "record", dangerous = dangerous),
        )
        var calls = 0

        override fun score(input: String, context: com.airi.assistant.ai.skills.SkillContext) = 100

        override suspend fun execute(params: Map<String, Any>): SkillResult {
            calls++
            return SkillResult(true, "skill-ok", skillName = skillId)
        }
    }

    private class ApproveAllGate : SkillApprovalGate {
        override suspend fun awaitApproval(request: SkillApprovalRequest) = true
        override fun approveFromTrustedUi(approvalId: String) = true
        override fun denyFromTrustedUi(approvalId: String) = false
    }

    private class ScriptedOrchestrator(vararg responses: String) : AgentOrchestrator {
        private val responses = ArrayDeque(responses.toList())

        override suspend fun executeStream(
            request: ExecutionRequest,
            context: Context,
            onToken: suspend (String) -> Unit,
            onComplete: suspend (String, Long, ExecOrigin, CompletionMetadata) -> Unit,
            onError: suspend (String, ExecOrigin) -> Unit,
        ) = onComplete(responses.removeFirst(), 1L, ExecOrigin.LOCAL, CompletionMetadata())
    }
}
