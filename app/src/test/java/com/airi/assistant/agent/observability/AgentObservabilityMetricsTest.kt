package com.airi.assistant.agent.observability

import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentObservabilityMetricsTest {
    @Test
    fun metricsAreDerivedFromCanonicalEvents() {
        val events = listOf(
            ExecutionTraceEvent("run", 1, 100, ExecutionTraceKind.EXECUTION_STARTED, machineTag = "start"),
            ExecutionTraceEvent("run", 2, 130, ExecutionTraceKind.TOOL_COMPLETED, durationMs = 30, machineTag = "file_created"),
            ExecutionTraceEvent("run", 3, 160, ExecutionTraceKind.TOOL_FAILED, durationMs = 10, errorCode = "genui_validation_failed", machineTag = "runtime_genui_action"),
            ExecutionTraceEvent("run", 4, 180, ExecutionTraceKind.RECOVERING),
            ExecutionTraceEvent("run", 5, 200, ExecutionTraceKind.TOOL_UNKNOWN),
            ExecutionTraceEvent("run", 6, 220, ExecutionTraceKind.COMPLETED),
        )

        val metrics = AgentObservabilityMetrics.from(events)
        assertEquals(120L, metrics.runDurationMs)
        assertEquals(40L, metrics.toolDurationMs)
        assertEquals(0.5, metrics.toolFailureRate, 0.0001)
        assertEquals(1, metrics.recoveryCount)
        assertEquals(1, metrics.unknownOperationCount)
        assertEquals(1, metrics.genUiValidationFailures)
        assertEquals(1, metrics.artifactCreationCount)
        assertTrue(metrics.localRuntimeMemoryUsageBytes == null)
    }
}
