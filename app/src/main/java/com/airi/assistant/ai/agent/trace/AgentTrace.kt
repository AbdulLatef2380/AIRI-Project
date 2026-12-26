package com.airi.assistant.ai.agent.trace

import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceStatus
import java.util.UUID

data class AgentTrace(
    /** Version of the persisted reconstruction contract, not the app version. */
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val id: String = UUID.randomUUID().toString(),
    /** Stable log identity. Legacy traces use [id] as their trace identity. */
    val traceId: String = id,
    val originalInput: String,
    val steps: List<AgentStep> = emptyList(),
    val finalResult: String = "",
    val success: Boolean = false,
    /** The turn delivered its answer, even if a step inside it failed (so [success] stays false). */
    val answered: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    /** Chat execution that produced this trace; blank for legacy skill dispatch. */
    val executionId: String = "",
    /** Persisted chat message that carries the answer; null when not tied to one. */
    val messageId: Long? = null,
    /** Chat session that owns the execution; blank when unknown. */
    val sessionId: String = "",
    /** Stable logical agent identity that owned this execution. */
    val agentId: String = DEFAULT_AGENT_ID,
    /** Build/release version of the owning agent implementation. */
    val agentVersion: String = DEFAULT_AGENT_VERSION,
    /** [SOURCE_CHAT] or [SOURCE_SKILL]. */
    val source: String = SOURCE_SKILL,
    /** Model selected at dispatch; a runtime fallback may have served another model. */
    val model: String? = null,
    /** Provider selected at dispatch; a runtime fallback may have served another provider. */
    val provider: String? = null,
    /** Model/provider requested before routing or fallback. */
    val requestedModel: String? = null,
    val requestedProvider: String? = null,
    /** Model/provider that actually served the response. */
    val resolvedModel: String? = null,
    val resolvedProvider: String? = null,
    /** Redacted reason for changing the requested target, when applicable. */
    val fallbackReason: String? = null,
    /** Approximate visible-output token count; this is not provider-reported usage. */
    val estimatedOutputTokens: Int? = null,
    /** Measured from request dispatch to the first non-blank visible token chunk. */
    val firstVisibleTokenLatencyMs: Long? = null,
    /** True when steps beyond [AgentTraceManager.MAX_STEPS] were dropped. */
    val truncated: Boolean = false,
    /** Number of steps dropped because of the cap. */
    val droppedSteps: Int = 0,
    /**
     * Position in [steps] where the dropped steps used to be: 0 when the oldest steps were dropped
     * ([AgentTraceManager.addStep]), 1 when the first step was kept and the middle was dropped
     * ([ChatExecutionTraceMapper]). Lets the log show a gap marker where the missing steps were.
     */
    val droppedAtIndex: Int = 0,
    /**
     * True while the execution is still running. Such a trace is a live snapshot built by
     * [LiveTraceBridge]: it is shown in the log but never written to disk, and it is replaced by
     * the final record (same [id]) when the run ends.
     */
    val inProgress: Boolean = false,
    /** Ordered, redacted source events retained independently of the UI step projection. */
    val timeline: List<ExecutionTraceEvent> = emptyList(),
    /** True when the source event buffer indicates that part of the timeline was evicted. */
    val timelineTruncated: Boolean = false,
    /**
     * Name of the [com.airi.assistant.core.ExecutionTraceKind] that closed the execution (COMPLETED,
     * FAILED, CANCELLED, TIMED_OUT, APPROVAL_CANCELLED, APPROVAL_TIMEOUT); null while running and for
     * legacy records. Stored explicitly so "cancelled by the user" is never guessed from answer text.
     */
    val terminalKind: String? = null,
) {
    /** Whether this record contains enough source evidence for deterministic replay analysis. */
    val isReconstructable: Boolean
        get() {
            if (timeline.isEmpty() || timelineTruncated) return false
            val ordered = timeline.sortedBy { it.sequence }
            val terminal = ordered.lastOrNull { it.kind.name in TERMINAL_KINDS }
            if (terminal == null || terminal.status !in TERMINAL_STATUSES) return false
            return ordered.map { it.sequence } ==
                (ordered.first().sequence..ordered.last().sequence).toList()
        }

    val terminalEventId: String?
        get() = timeline.maxByOrNull { it.sequence }
            ?.takeIf { it.kind.name in TERMINAL_KINDS }?.eventId

    /** Stable hierarchical view of the flat persisted steps. */
    val hierarchy: List<AgentTraceNode>
        get() {
            val allNodes = steps
                .sortedWith(compareBy<AgentStep> { it.sequence }.thenBy { it.eventId }.thenBy { it.stepIndex })
                .map { AgentTraceNode(it) }
            val nodes = allNodes.flatMap { node ->
                listOfNotNull(
                    node.step.eventId.takeIf { it.isNotBlank() }?.let { it to node },
                    node.step.actionId?.takeIf { it.isNotBlank() }?.let { it to node },
                    "step:${node.step.stepIndex}" to node,
                )
            }.toMap()
            val roots = mutableListOf<AgentTraceNode>()
            allNodes.forEach { node ->
                val parent = node.step.parentId?.let { nodes[it] }
                // A self-parent or a parent chain that leads back to this node would make the node a
                // child of itself and remove it from the roots; such a node is kept as a root instead.
                if (parent == null || parent === node || node.contains(parent)) roots += node
                else parent.children += node
            }
            return roots
        }

    /** Explicit correlation tuple used when navigating from a log to chat. */
    val correlationKey: String
        get() = "traceId=$traceId|executionId=$executionId|messageId=${messageId?.toString().orEmpty()}|sessionId=$sessionId"

    // Model turns are bookkeeping about the model, not units of work: they never change the step
    // counters or the error state that the run card, logs and notifications are built on.
    val stepCount: Int get() = steps.count { it.type != AgentStepType.MODEL_TURN }
    val successCount: Int get() = steps.count {
        it.type != AgentStepType.MODEL_TURN &&
            it.traceStatus == com.airi.assistant.core.ExecutionTraceStatus.COMPLETED &&
            it.success
    }
    val hasErrors: Boolean get() = steps.any {
        it.type != AgentStepType.MODEL_TURN &&
            (it.traceStatus == com.airi.assistant.core.ExecutionTraceStatus.FAILED ||
                it.traceStatus == com.airi.assistant.core.ExecutionTraceStatus.CANCELLED ||
                it.error != null)
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
        const val DEFAULT_AGENT_ID = "chat_agent"
        const val DEFAULT_AGENT_VERSION = "unknown"
        const val SOURCE_SKILL = "skill"
        const val SOURCE_CHAT = "chat"
        private val TERMINAL_KINDS: Set<String> = com.airi.assistant.core.EXECUTION_TERMINAL_KINDS.map { it.name }.toSet()
        private val TERMINAL_STATUSES = setOf(
            ExecutionTraceStatus.COMPLETED,
            ExecutionTraceStatus.FAILED,
            ExecutionTraceStatus.CANCELLED,
        )
    }
}

/** A non-persisted tree node used by run history and trace consumers. */
class AgentTraceNode(val step: AgentStep) {
    val children: MutableList<AgentTraceNode> = mutableListOf()

    /** True when [other] is one of this node's descendants. */
    fun contains(other: AgentTraceNode): Boolean = children.any { it === other || it.contains(other) }
}
