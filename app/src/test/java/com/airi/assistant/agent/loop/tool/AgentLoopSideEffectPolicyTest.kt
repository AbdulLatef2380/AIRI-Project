package com.airi.assistant.agent.loop.tool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopSideEffectPolicyTest {

    @Test
    fun readAndConversationToolsRemainAvailableWithoutDurableContext() {
        listOf("read_screen", "web_search", "fetch_url", "memory_recall", "calendar_read")
            .forEach { tool ->
                assertEquals(
                    AgentLoopSideEffectPolicy.Decision.ALLOW_READ,
                    AgentLoopSideEffectPolicy.decide(tool, hasDurableExecutionContext = false)
                )
            }
    }

    @Test
    fun internalConfirmationProtocolIsNotModelReadableOrCallableAsAReadTool() {
        assertEquals(
            AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED,
            AgentLoopSideEffectPolicy.decide("ask_confirmation", hasDurableExecutionContext = false),
        )
    }

    @Test
    fun writeAndLiveDeviceToolsFailClosedWithoutDurableContext() {
        listOf("calendar_create", "create_note", "set_alarm", "open_app", "tap", "type_text", "scroll_down", "go_back", "flashlight", "terminal_execute")
            .forEach { tool ->
                assertEquals(
                    AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED,
                    AgentLoopSideEffectPolicy.decide(tool, hasDurableExecutionContext = false)
                )
            }
    }

    @Test
    fun typedDeviceActionsAreAdmittedOnlyWithDurableContext() {
        assertEquals(
            AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_CALENDAR_CREATE,
            AgentLoopSideEffectPolicy.decide("calendar_create", hasDurableExecutionContext = true)
        )
        listOf("create_note", "set_alarm", "open_app", "tap", "type_text", "scroll_down", "go_back", "flashlight")
            .forEach { tool ->
                assertEquals(
                    AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_DEVICE_ACTION,
                    AgentLoopSideEffectPolicy.decide(tool, hasDurableExecutionContext = true)
                )
            }
        assertEquals(
            AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_TERMINAL,
            AgentLoopSideEffectPolicy.decide("terminal_execute", hasDurableExecutionContext = true)
        )
        val blocked = AgentLoopSideEffectPolicy.blockedMessage("calendar_create")
        assertTrue(blocked.contains("not performed"))
        assertFalse(blocked.contains("Tell the user"))
        assertFalse(blocked.contains("Do not quote"))
        assertFalse(blocked.contains("task-owned"))
    }

    @Test
    fun schemaMetadataControlsUnknownSideEffectName() {
        val customWrite = ToolSchema(
            name = "connector_custom_create_record",
            description = "Create a record in an external service",
            sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_DURABLE_CONTEXT,
        )
        assertEquals(
            AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED,
            AgentLoopSideEffectPolicy.decide(customWrite, hasDurableExecutionContext = false),
        )
        assertEquals(
            AgentLoopSideEffectPolicy.Decision.ALLOW_READ,
            AgentLoopSideEffectPolicy.decide(
                customWrite.copy(sideEffectPolicy = ToolSchema.SideEffectPolicy.READ_ONLY),
                hasDurableExecutionContext = false,
            ),
        )
    }

    @Test
    fun writeFileIsAdmittedOnlyWithADurableContext() {
        assertEquals(
            AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED,
            AgentLoopSideEffectPolicy.decide("write_file", hasDurableExecutionContext = false)
        )
        assertEquals(
            AgentLoopSideEffectPolicy.Decision.ALLOW_TYPED_FILE_WRITE,
            AgentLoopSideEffectPolicy.decide("write_file", hasDurableExecutionContext = true)
        )
    }

    @Test
    fun skillToolsAlwaysUseTheDedicatedSandboxRoute() {
        val readSkill = ToolSchema(
            name = "skill_reader_lookup",
            description = "Read skill",
            sideEffectPolicy = ToolSchema.SideEffectPolicy.READ_ONLY,
        )
        val dangerousSkill = readSkill.copy(
            name = "skill_writer_apply",
            sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_USER_CONFIRMATION,
            actionClass = ToolSchema.ActionClass.APPROVAL_REQUIRED,
        )

        assertEquals(AgentLoopSideEffectPolicy.Decision.ALLOW_SKILL,
            AgentLoopSideEffectPolicy.decide(readSkill, hasDurableExecutionContext = false))
        assertEquals(AgentLoopSideEffectPolicy.Decision.ALLOW_SKILL,
            AgentLoopSideEffectPolicy.decide(dangerousSkill, hasDurableExecutionContext = true))
        assertEquals(AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED,
            AgentLoopSideEffectPolicy.decide(dangerousSkill, hasDurableExecutionContext = false))
    }

    @Test
    fun memorySaveNeedsAnExplicitCurrentRequestEvenWithDurableContext() {
        val memorySave = ToolSchema(
            name = ToolSchema.MEMORY_SAVE_TOOL_NAME,
            description = "Save a user-requested fact",
            sideEffectPolicy = ToolSchema.SideEffectPolicy.REQUIRES_EXPLICIT_REQUEST,
        )

        assertEquals(
            AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED,
            AgentLoopSideEffectPolicy.decide(memorySave, hasDurableExecutionContext = false),
        )
        assertEquals(
            AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED,
            AgentLoopSideEffectPolicy.decide(memorySave, hasDurableExecutionContext = true),
        )
        assertEquals(
            AgentLoopSideEffectPolicy.Decision.ALLOW_EXPLICIT_MEMORY_SAVE,
            AgentLoopSideEffectPolicy.decide(
                memorySave,
                hasDurableExecutionContext = false,
                explicitlyRequested = true,
            ),
        )
        assertEquals(
            AgentLoopSideEffectPolicy.Decision.DURABLE_CONTEXT_REQUIRED,
            AgentLoopSideEffectPolicy.decide(
                memorySave.copy(sideEffectPolicy = ToolSchema.SideEffectPolicy.READ_ONLY),
                hasDurableExecutionContext = true,
                explicitlyRequested = true,
            ),
        )
    }
}
