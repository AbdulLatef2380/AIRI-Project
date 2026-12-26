package com.airi.assistant.ui.generative

import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.ExecutionTraceStatus

/**
 * Decides how a submitted GenUI action ended. Choosing an option is often answered in
 * prose, so a tool run is not required; a turn whose only tool work failed is a failure.
 */
object GenerativeUiActionOutcomePolicy {
    fun succeeded(
        terminalKind: ExecutionTraceKind?,
        events: List<Pair<ExecutionTraceKind, ExecutionTraceStatus?>>,
        answer: String,
    ): Boolean {
        if (terminalKind != ExecutionTraceKind.COMPLETED) return false
        val toolSucceeded = events.any { (kind, status) ->
            kind == ExecutionTraceKind.TOOL_COMPLETED && status == ExecutionTraceStatus.COMPLETED
        }
        if (toolSucceeded) return true
        return answer.isNotBlank() && events.none { it.first == ExecutionTraceKind.TOOL_FAILED }
    }
}
