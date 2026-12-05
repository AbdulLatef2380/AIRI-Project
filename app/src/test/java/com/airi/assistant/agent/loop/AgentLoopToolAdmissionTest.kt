package com.airi.assistant.agent.loop

import com.airi.assistant.agent.loop.tool.BuiltinTools
import com.airi.assistant.agent.loop.tool.AgentLoopSideEffectPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopToolAdmissionTest {
    @Test
    fun readOnlyToolsRemainAvailableWithoutDurableContext() {
        val admitted = AgentLoopToolAdmission.filter(
            tools = listOf(BuiltinTools.WEB_SEARCH, BuiltinTools.CALENDAR_CREATE),
            hasExecutionContext = false,
            hasCalendarRuntime = false,
            terminalEnabled = true,
        )

        assertEquals(listOf("web_search"), admitted.map { it.name })
    }

    @Test
    fun calendarWriteRequiresBothTypedContextAndRuntime() {
        val calendar = listOf(BuiltinTools.CALENDAR_CREATE)
        assertTrue(AgentLoopToolAdmission.filter(calendar, true, true, true).isNotEmpty())
        assertTrue(AgentLoopToolAdmission.filter(calendar, true, false, true).isEmpty())
        assertTrue(AgentLoopToolAdmission.filter(calendar, false, true, true).isEmpty())
    }

    @Test
    fun terminalGateIsIndependentFromOtherDurableTools() {
        val tools = listOf(BuiltinTools.TERMINAL_EXECUTE, BuiltinTools.WRITE_FILE)
        val admitted = AgentLoopToolAdmission.filter(tools, true, false, false)
        assertEquals(listOf("write_file"), admitted.map { it.name })
    }

    @Test
    fun artifactToolsUseTheTypedDurableRoute() {
        val artifacts = listOf(
            BuiltinTools.GENERATE_DOCUMENT,
            BuiltinTools.GENERATE_SPREADSHEET,
            BuiltinTools.GENERATE_PDF,
            BuiltinTools.PROCESS_IMAGE,
            BuiltinTools.GENERATE_IMAGE_FROM_PROMPT,
            BuiltinTools.PROCESS_AUDIO,
            BuiltinTools.PROCESS_VIDEO,
            BuiltinTools.COMPRESS_FILES,
        )

        assertEquals(artifacts.map { it.name }, AgentLoopToolAdmission.filter(artifacts, true, false, true).map { it.name })
        assertTrue(AgentLoopToolAdmission.filter(artifacts, false, false, true).isEmpty())
        assertTrue(artifacts.all {
            AgentLoopSideEffectPolicy.decide(it, true) == AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_ARTIFACT_WRITE
        })
    }

    @Test
    fun noRegisteredArtifactIsSilentlyMarkedAsIntentionallyBlocked() {
        assertTrue(AgentLoopToolAdmission.INTENTIONALLY_BLOCKED_WITHOUT_TYPED_ROUTE.isEmpty())
    }

    @Test
    fun userRequestedArtifactsDoNotCarryASecondApprovalGate() {
        val artifacts = listOf(
            BuiltinTools.GENERATE_PRESENTATION,
            BuiltinTools.GENERATE_DOCUMENT,
            BuiltinTools.GENERATE_IMAGE_FROM_PROMPT,
            BuiltinTools.GENERATE_MUSIC_FROM_PROMPT,
            BuiltinTools.GENERATE_VIDEO_FROM_PROMPT,
        )

        assertTrue(artifacts.all { it.actionClass != com.airi.assistant.agent.loop.tool.ToolSchema.ActionClass.APPROVAL_REQUIRED })
        assertEquals(
            com.airi.assistant.agent.loop.tool.ToolSchema.ActionClass.HIGH_IMPACT,
            BuiltinTools.CALENDAR_CREATE.actionClass,
        )
    }

    @Test
    fun explicitMemorySaveAdmissionDoesNotAuthorizeOtherSkillTools() {
        val memorySaveName = com.airi.assistant.agent.loop.tool.ToolSchema.MEMORY_SAVE_TOOL_NAME
        val tools = listOf(
            com.airi.assistant.agent.loop.tool.ToolSchema(
                name = memorySaveName,
                description = "Save memory",
                sideEffectPolicy = com.airi.assistant.agent.loop.tool.ToolSchema.SideEffectPolicy.REQUIRES_EXPLICIT_REQUEST,
            ),
            com.airi.assistant.agent.loop.tool.ToolSchema(
                name = "skill_memory_manager_memory_recall",
                description = "Recall memory",
            ),
        )

        assertTrue(AgentLoopToolAdmission.filter(tools, false, false, true).isEmpty())
        val admitted = AgentLoopToolAdmission.filter(
            tools = tools,
            hasExecutionContext = false,
            hasCalendarRuntime = false,
            terminalEnabled = true,
            explicitlyRequestedToolNames = setOf(memorySaveName),
        )
        assertEquals(listOf(memorySaveName), admitted.map { it.name })
    }
}
