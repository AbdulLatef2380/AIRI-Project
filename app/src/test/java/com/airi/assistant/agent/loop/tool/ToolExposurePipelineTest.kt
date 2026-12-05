package com.airi.assistant.agent.loop.tool

import com.airi.assistant.ai.QueryType
import com.airi.assistant.agent.loop.AgentLoopToolAdmission
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolExposurePipelineTest {

    @Test
    fun releaseAndMissingOwnerAdmissionIsAppliedBeforePromptSelection() {
        val result = ToolExposurePipeline.resolve(
            candidates = listOf(
                ToolSchema("terminal_execute", "Run a shell command"),
                ToolSchema("write_file", "Write a file"),
                ToolSchema("current_time", "Read the current time"),
            ),
            queryType = QueryType.SIMPLE,
            modelId = "model",
            providerId = "local",
            codeTask = false,
            promptBudgetChars = 8_000,
            admission = { permitted ->
                AgentLoopToolAdmission.filter(
                    tools = permitted,
                    hasExecutionContext = false,
                    hasCalendarRuntime = false,
                    terminalEnabled = false,
                )
            },
        )

        assertTrue(result.permitted.any { it.name == "current_time" })
        assertFalse(result.permitted.any { it.name == "terminal_execute" })
        assertFalse(result.permitted.any { it.name == "write_file" })
        assertFalse(result.selection.tools.any { it.name == "terminal_execute" })
        assertFalse(result.selection.tools.any { it.name == "write_file" })
    }
}
