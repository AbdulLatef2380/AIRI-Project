package com.airi.assistant.data.run

import com.airi.assistant.ai.agent.trace.AgentStep
import com.airi.assistant.ai.agent.trace.AgentStepType
import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceStatus

/**
 * Part 5 §6: rebuilds an [AgentTrace] from the Room rows, so the run screen can open a run that the
 * in-memory trace store no longer holds (older than its retention, or lost with the process).
 *
 * Rows written since schema 2 carry the full request and answer; older rows fall back to the title and
 * the preview. A step's arguments are always the stored capped preview, so the result stays read-only.
 * A run still marked RUNNING has no live producer any more and is shown as an interrupted (failed)
 * run rather than a spinner that never ends.
 */
object AgentRunRebuilder {
    private val PARAM_SPLIT = Regex(";\\s+(?=[A-Za-z_][A-Za-z0-9_]*=)")
    private const val CANCELLED_MARKER = "cancelled"

    fun toTrace(run: AgentRunEntity, events: List<AgentRunEventEntity>): AgentTrace {
        val steps = events.sortedBy { it.sequence }.mapIndexed { index, e -> toStep(e, index) }
        val success = run.status == "COMPLETED"
        val timeline = events.sortedBy { it.sequence }.map { event ->
            toExecutionEvent(run, event)
        }
        // Schema 2 rows carry the full text; older rows fall back to the title and the preview.
        val answerText = run.answer.ifEmpty { run.resultPreview }
        val finalResult = when {
            run.status == "CANCELLED" ->
                answerText.takeIf { it.contains("cancel", ignoreCase = true) } ?: CANCELLED_MARKER
            else -> answerText
        }
        return AgentTrace(
            id = run.id,
            traceId = run.id,
            originalInput = run.request.ifEmpty { run.title },
            steps = steps,
            finalResult = finalResult,
            success = success,
            timestamp = run.startedAtMs,
            executionId = run.executionId,
            timeline = timeline,
            messageId = run.messageId,
            sessionId = run.sessionId,
            source = AgentTrace.SOURCE_CHAT,
            model = run.model,
            provider = run.provider,
            resolvedModel = run.model,
            resolvedProvider = run.provider,
            inProgress = false,
            // The row's status is the stored terminal outcome; it keeps "cancelled" distinct from "failed".
            terminalKind = when (run.status) {
                "COMPLETED", "FAILED", "CANCELLED" -> run.status
                else -> null
            },
        )
    }

    fun toExecutionEvent(run: AgentRunEntity, event: AgentRunEventEntity): ExecutionTraceEvent {
        val encodedType = event.type.split('|')
        val kind = encodedType.drop(1).asSequence()
            .mapNotNull { value -> runCatching { ExecutionTraceKind.valueOf(value) }.getOrNull() }
            .firstOrNull()
            ?: runCatching { ExecutionTraceKind.valueOf(encodedType.first()) }.getOrElse {
                when (event.status) {
                    "COMPLETED" -> ExecutionTraceKind.TOOL_COMPLETED
                    "CANCELLED" -> ExecutionTraceKind.TOOL_CANCELLED
                    "RUNNING", "PENDING" -> ExecutionTraceKind.TOOL_STARTED
                    else -> ExecutionTraceKind.TOOL_FAILED
                }
            }
        return ExecutionTraceEvent(
            executionId = run.executionId.ifBlank { run.id },
            sequence = event.sequence,
            timestampMs = event.timestampMs,
            kind = kind,
            summary = event.title,
            detail = event.outputPreview.ifBlank { null },
            actionId = event.actionId,
            durationMs = event.durationMs,
            errorCode = event.errorCode,
            sessionId = run.sessionId,
            messageId = run.messageId,
            parentId = event.parentId,
            taskId = event.taskId,
            runId = event.taskRunId,
            stepId = event.eventId,
            machineTag = event.type,
            provenance = event.category,
            inputParams = parseParams(event.inputPreview),
            outputSummary = event.outputPreview.ifBlank { null },
        )
    }

    internal fun parseParams(preview: String): Map<String, String> {
        if (preview.isBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        preview.split(PARAM_SPLIT).forEach { part ->
            val eq = part.indexOf('=')
            if (eq > 0) out[part.substring(0, eq)] = part.substring(eq + 1)
        }
        return out
    }

    fun toStep(e: AgentRunEventEntity, index: Int): AgentStep {
        val encodedType = e.type.split('|')
        val traceStatus = runCatching { ExecutionTraceStatus.valueOf(e.status) }
            .getOrDefault(if (e.status == "COMPLETED") ExecutionTraceStatus.COMPLETED else ExecutionTraceStatus.FAILED)
        val ok = traceStatus == ExecutionTraceStatus.COMPLETED
        return AgentStep(
            stepIndex = index,
            type = AgentStepType.values().firstOrNull { it.name == encodedType.first() } ?: AgentStepType.TASK_STEP,
            name = e.title,
            inputParams = parseParams(e.inputPreview),
            outputSummary = if (ok) e.outputPreview else "",
            success = ok,
            error = if (ok) null else e.outputPreview.ifBlank { e.errorCode ?: "tool_error" },
            durationMs = e.durationMs ?: 0L,
            timestampMs = e.timestampMs,
            parentId = e.parentId,
            actionId = e.actionId,
            eventId = e.eventId,
            traceStatus = traceStatus,
            lifecycleKinds = encodedType.drop(1).mapNotNull { value ->
                runCatching { ExecutionTraceKind.valueOf(value) }.getOrNull()
            },
            sequence = e.sequence,
        )
    }
}
