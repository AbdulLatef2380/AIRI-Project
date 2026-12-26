package com.airi.assistant.ai.agent.trace

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtlpTraceExportTest {
    @Test
    fun exportsStructureWithoutContent() {
        val json = AgentTrace(
            originalInput = "private request",
            finalResult = "private answer",
            steps = listOf(
                AgentStep(
                    stepIndex = 0,
                    type = AgentStepType.entries.first(),
                    name = "web_search",
                    inputParams = mapOf("query" to "private query"),
                    outputSummary = "private output",
                ),
            ),
        ).toOtlpJson()
        assertTrue(json.contains("\"name\":\"web_search\""))
        assertTrue(json.contains("\"parentSpanId\""))
        assertFalse(json.contains("private"))
    }
}
