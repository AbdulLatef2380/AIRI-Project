package com.airi.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionTraceExportTest {
    @Test
    fun exportContainsEvidenceRelationsAndHashWithoutSecrets() {
        val json = ExecutionTraceExport.toJson(
            events = listOf(
                ExecutionTraceEvent(
                    executionId = "run-1",
                    sequence = 1,
                    timestampMs = 10,
                    kind = ExecutionTraceKind.TOOL_COMPLETED,
                    summary = "Read file /home/user/private.txt",
                    toolName = "read_file",
                    inputParams = mapOf("prompt" to "my secret token=abc123456", "path" to "/sdcard/private.txt"),
                    taskId = "task-1",
                    runId = "run-1",
                    stepId = "step-1",
                ),
            ),
            metadata = mapOf("model" to "gemini", "authorization" to "Bearer super-secret-value"),
        )

        assertTrue(json.contains("sha256"))
        assertFalse(json.contains("task-1"))
        assertFalse(json.contains("step-1"))
        assertFalse(json.contains("super-secret-value"))
        assertFalse(json.contains("abc123456"))
        assertFalse(json.contains("/home/user/private.txt"))
        assertFalse(json.contains("Read file /home/user/private.txt"))
        assertFalse(json.contains("inputParams"))
        assertTrue(json.contains("inputParamKeys"))
        assertTrue(json.contains("evidenceSummary"))
    }

    @Test
    fun exportDeduplicatesAndBoundsEvents() {
        val event = ExecutionTraceEvent("run", 1, 1, ExecutionTraceKind.PLANNING, summary = "plan")
        val json = ExecutionTraceExport.toJson(listOf(event, event))
        assertTrue(json.contains("\"eventCount\":1"))
        assertTrue(json.length <= ExecutionTraceExport.MAX_EXPORT_CHARS)
    }
}
