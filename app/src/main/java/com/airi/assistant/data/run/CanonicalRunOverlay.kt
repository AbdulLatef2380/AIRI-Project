package com.airi.assistant.data.run

import com.airi.assistant.ai.agent.trace.AgentTrace

/**
 * Makes the canonical (Room) outcome authoritative over the live trace store. The live trace keeps
 * its richer steps; only the run's outcome is taken from the canonical row of the same execution and
 * task, so a screen can no longer show "running" or "succeeded" for a run the durable log closed
 * differently.
 */
object CanonicalRunOverlay {
    private val TERMINAL = setOf("COMPLETED", "FAILED", "CANCELLED")

    fun apply(live: List<AgentTrace>, rows: List<AgentRunEntity>): List<AgentTrace> {
        if (rows.isEmpty()) return live
        val outcomes = rows.asSequence()
            .filter { it.canonicalTaskId != null && it.executionId.isNotBlank() && it.status in TERMINAL }
            .associate { (it.executionId to it.canonicalTaskId) to it.status }
        if (outcomes.isEmpty()) return live
        return live.map { trace ->
            val taskId = trace.timeline.firstNotNullOfOrNull { it.taskId?.takeIf(String::isNotBlank) }
            val status = outcomes[trace.executionId to taskId] ?: return@map trace
            if (!trace.inProgress && trace.terminalKind == status) return@map trace
            trace.copy(inProgress = false, terminalKind = status, success = status == "COMPLETED")
        }
    }
}
