package com.airi.assistant.agent.request

import com.airi.assistant.agent.loop.tool.ToolSchema
import com.airi.assistant.execution.ExecutionRequest.ToolChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestExecutionPolicyTest {
    private val review = AgentRequestPlanner.RequestMode.PROMPT_REVIEW
    private val standard = AgentRequestPlanner.RequestMode.STANDARD
    private val tools = listOf(
        ToolSchema(name = "write_file", description = "Create a file"),
        ToolSchema(name = "connector_github_create_issue", description = "Create a GitHub issue"),
    )

    @Test
    fun promptReviewRemovesRuntimeToolsAndToolCallsEvenWhenModelReturnsThem() {
        assertFalse(RequestExecutionPolicy.allowsToolDispatch(review))
        assertTrue(RequestExecutionPolicy.toolsForDispatch(review, tools).isEmpty())
        assertTrue(RequestExecutionPolicy.toolCallsForDispatch(review, listOf("terminal_execute", "write_file")).isEmpty())
        assertEquals(ToolChoice.NONE, RequestExecutionPolicy.toolChoice(review, ToolChoice.REQUIRED))
    }

    @Test
    fun promptReviewCannotEnterPlanModeOrGenerativeUi() {
        assertFalse(RequestExecutionPolicy.planModeEnabled(review, requested = true))
        assertFalse(RequestExecutionPolicy.generativeUiEnabled(review, requested = true))
    }

    @Test
    fun standardModePreservesExistingExecutionChoices() {
        assertTrue(RequestExecutionPolicy.allowsToolDispatch(standard))
        assertEquals(tools, RequestExecutionPolicy.toolsForDispatch(standard, tools))
        assertEquals(listOf("write_file"), RequestExecutionPolicy.toolCallsForDispatch(standard, listOf("write_file")))
        assertEquals(ToolChoice.REQUIRED, RequestExecutionPolicy.toolChoice(standard, ToolChoice.REQUIRED))
        assertTrue(RequestExecutionPolicy.planModeEnabled(standard, requested = true))
        assertTrue(RequestExecutionPolicy.generativeUiEnabled(standard, requested = true))
    }
}
