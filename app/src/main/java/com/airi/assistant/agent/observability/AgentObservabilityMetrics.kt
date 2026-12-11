package com.airi.assistant.agent.observability

import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceKind

/** Metrics projection; it never stores prompts, messages, or provider payloads. */
data class AgentObservabilityMetrics(
    val taskDurationMs: Long? = null,
    val runDurationMs: Long? = null,
    val modelLatencyMs: Long? = null,
    val firstTokenLatencyMs: Long? = null,
    val toolDurationMs: Long = 0L,
    val toolFailureRate: Double = 0.0,
    val fallbackRate: Double = 0.0,
    val recoveryCount: Int = 0,
    val unknownOperationCount: Int = 0,
    val approvalWaitDurationMs: Long = 0L,
    val externalWaitDurationMs: Long = 0L,
    val genUiValidationFailures: Int = 0,
    val artifactCreationCount: Int = 0,
    val localRuntimeMemoryUsageBytes: Long? = null,
) {
    companion object {
        fun from(events: List<ExecutionTraceEvent>): AgentObservabilityMetrics {
            val ordered = events.distinctBy { it.eventId }.sortedWith(compareBy<ExecutionTraceEvent> { it.timestampMs }.thenBy { it.sequence })
            if (ordered.isEmpty()) return AgentObservabilityMetrics()
            val first = ordered.first().timestampMs
            val last = ordered.last().timestampMs
            val tools = ordered.filter { it.kind in TOOL_TERMINAL_KINDS }
            val failures = tools.count { it.kind == ExecutionTraceKind.TOOL_FAILED }
            val waiting = ordered.filter { it.kind == ExecutionTraceKind.WAITING_FOR_APPROVAL }
            val external = ordered.filter { it.status.name == "WAITING" && it.kind != ExecutionTraceKind.WAITING_FOR_APPROVAL }
            val genUiFailures = ordered.count { event ->
                event.kind == ExecutionTraceKind.TOOL_FAILED &&
                    (event.machineTag.orEmpty().contains("genui", ignoreCase = true) ||
                        event.errorCode.orEmpty().contains("genui", ignoreCase = true))
            }
            val artifacts = ordered.count { event ->
                event.machineTag == "file_created" || event.provenance.orEmpty().startsWith("artifact")
            }
            val fallbackSignals = ordered.count { event ->
                event.machineTag.orEmpty().contains("fallback", ignoreCase = true) ||
                    event.errorCode.orEmpty().contains("fallback", ignoreCase = true)
            }
            val modelLatency = ordered.lastOrNull { it.machineTag == "model_completed" }?.durationMs
            val firstToken = ordered.firstOrNull { it.machineTag == "first_token" }?.durationMs
            return AgentObservabilityMetrics(
                taskDurationMs = last - first,
                runDurationMs = last - first,
                modelLatencyMs = modelLatency,
                firstTokenLatencyMs = firstToken,
                toolDurationMs = tools.sumOf { it.durationMs?.coerceAtLeast(0L) ?: 0L },
                toolFailureRate = if (tools.isEmpty()) 0.0 else failures.toDouble() / tools.size,
                fallbackRate = if (ordered.isEmpty()) 0.0 else fallbackSignals.toDouble() / ordered.size,
                recoveryCount = ordered.count { it.kind == ExecutionTraceKind.RECOVERING },
                unknownOperationCount = ordered.count { it.kind == ExecutionTraceKind.TOOL_UNKNOWN },
                approvalWaitDurationMs = waiting.sumOf { it.durationMs?.coerceAtLeast(0L) ?: 0L },
                externalWaitDurationMs = external.sumOf { it.durationMs?.coerceAtLeast(0L) ?: 0L },
                genUiValidationFailures = genUiFailures,
                artifactCreationCount = artifacts,
            )
        }

        private val TOOL_TERMINAL_KINDS = setOf(
            ExecutionTraceKind.TOOL_COMPLETED,
            ExecutionTraceKind.TOOL_FAILED,
            ExecutionTraceKind.TOOL_CANCELLED,
        )
    }
}
