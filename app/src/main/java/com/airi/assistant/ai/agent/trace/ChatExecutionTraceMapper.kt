package com.airi.assistant.ai.agent.trace

import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.ExecutionTraceStatus
import com.airi.assistant.core.isExecutionTerminal
import com.airi.assistant.execution.privacy.PrivacyGuard

/**
 * Converts the chat path's [ExecutionTraceEvent]s into an [AgentTrace] so the
 * agent-log screen shows real executions instead of an always-empty store.
 */
object ChatExecutionTraceMapper {

    fun toAgentTrace(
        executionId: String,
        sessionId: String,
        messageId: Long,
        userInput: String,
        events: List<ExecutionTraceEvent>,
        answerText: String,
        agentId: String = AgentTrace.DEFAULT_AGENT_ID,
        agentVersion: String = AgentTrace.DEFAULT_AGENT_VERSION,
        model: String? = null,
        provider: String? = null,
        requestedModel: String? = null,
        requestedProvider: String? = null,
        resolvedModel: String? = null,
        resolvedProvider: String? = null,
        fallbackReason: String? = null,
        estimatedOutputTokens: Int? = null,
        firstVisibleTokenLatencyMs: Long? = null,
        traceId: String? = null,
        /** Model calls of this execution (Part 5 §3.4); merged in as [AgentStepType.MODEL_TURN] steps. */
        modelTurns: List<ModelTurnRecord> = emptyList(),
    ): AgentTrace? {
        if (executionId.isBlank() || events.isEmpty()) return null

        val ordered = events.sortedWith(compareBy<ExecutionTraceEvent> { it.sequence }.thenBy { it.eventId })
        val timeline = ordered.map { event ->
            event.copy(
                executionId = safeIdentifier(event.executionId),
                sessionId = safeIdentifier(event.sessionId),
                taskId = event.taskId?.let(::safeIdentifier),
                runId = event.runId?.let(::safeIdentifier),
                stepId = event.stepId?.let(::safeIdentifier),
                actionId = event.actionId?.let(::safeIdentifier),
                parentId = event.parentId?.let(::safeIdentifier),
                machineTag = event.machineTag?.let(::safeIdentifier),
                summary = "${event.kind.name} event",
                detail = null,
                inputParams = TraceContentPolicy.redactParams(event.inputParams),
                outputSummary = event.outputSummary?.let { "Output omitted (${it.length} chars)" },
                errorCode = event.errorCode?.takeIf { it.matches(SAFE_ID) },
            )
        }
        val timelineTruncated = ordered.map { it.sequence }.let { sequence ->
            sequence.firstOrNull() != 1L || sequence.zipWithNext().any { (a, b) -> b != a + 1L }
        }
        // One shared definition of "the execution ended" (includes approval cancel/timeout).
        val terminal = ordered.lastOrNull { it.kind.isExecutionTerminal }
        // A trace without a terminal event is incomplete, never successful.
        // Success must be proven by an explicit COMPLETED event.
        // Every failed tool/step must also have a later recovery success. This
        // prevents a final COMPLETED event from masking an unrecovered failure.
        val verificationRequired = ordered.any { it.kind == ExecutionTraceKind.VERIFICATION_STARTED }
        val verificationPassed = ordered.any {
            it.kind == ExecutionTraceKind.VERIFICATION_PASSED &&
                it.sequence <= (terminal?.sequence ?: Long.MAX_VALUE)
        }
        val success = terminal?.kind == ExecutionTraceKind.COMPLETED &&
            hasRecoveredFailures(ordered, terminal.sequence) &&
            (!verificationRequired || verificationPassed)

        val outputByActionId = ordered
            .filter { it.kind == ExecutionTraceKind.TOOL_OUTPUT && it.actionId != null }
            .associateBy { it.actionId!! }
        val rawSteps = ordered.mapNotNull { stepFor(it, outputByActionId) }
        // Request/start/output/completion is one logical action. Keep every source phase
        // in lifecycleKinds rather than creating duplicate rows for one action.
        val folded = linkedMapOf<String, AgentStep>()
        rawSteps.forEach { step ->
            val key = step.actionId?.let { "action:$it" } ?: "event:${step.eventId}"
            val previous = folded[key]
            // A late success-looking phase (RESULT_RETURNED, TOOL_OUTPUT, ...) must never turn an action
            // that already failed, was cancelled or has an unknown outcome into a green step: the worst
            // terminal state wins and the failure evidence is kept.
            val previousFailed = previous != null && previous.isFailureLike()
            val keepsFailure = previousFailed && step.traceStatus == ExecutionTraceStatus.COMPLETED
            val recoveringAfterFailure = previousFailed && step.traceStatus == ExecutionTraceStatus.RECOVERING
            folded[key] = if (previous == null) step else step.copy(
                stepIndex = previous.stepIndex,
                success = if (keepsFailure || recoveringAfterFailure) false else step.success,
                traceStatus = if (keepsFailure) previous.failureStatus() else step.traceStatus,
                errorCode = if (keepsFailure) previous.errorCode else step.errorCode ?: previous.errorCode,
                lifecycleKinds = (previous.lifecycleKinds + step.lifecycleKinds).distinct(),
                inputParams = if (step.inputParams.isNotEmpty()) step.inputParams else previous.inputParams,
                // Terminal lifecycle events normally carry only a generic summary. Preserve
                // bounded TOOL_OUTPUT evidence already observed for this action.
                outputSummary = when {
                    step.lifecycleKinds.any { it == ExecutionTraceKind.TOOL_OUTPUT } -> step.outputSummary
                    previous.lifecycleKinds.any { it == ExecutionTraceKind.TOOL_OUTPUT } -> previous.outputSummary
                    step.outputSummary.isNotBlank() -> step.outputSummary
                    else -> previous.outputSummary
                },
                error = when {
                    keepsFailure -> previous.error
                    step.traceStatus == ExecutionTraceStatus.COMPLETED -> null
                    else -> step.error ?: previous.error
                },
                parentId = step.parentId ?: previous.parentId,
                orphanedParent = previous.orphanedParent || step.orphanedParent,
            )
        }
        val knownActionIds = ordered.mapNotNull { it.actionId }.toSet()
        val allSteps = folded.values.map { step ->
            val orphaned = step.parentId != null && step.parentId !in knownActionIds
            step.copy(
                orphanedParent = orphaned,
                name = if (orphaned) "orphaned_parent:${step.name}" else step.name,
            )
        }
        val kept = if (allSteps.size <= AgentTraceManager.MAX_STEPS) {
            allSteps
        } else {
            // Preserve context and the newest evidence where terminal failures,
            // recovery, and completion steps are recorded.
            listOf(allSteps.first()) + allSteps.takeLast(AgentTraceManager.MAX_STEPS - 1)
        }
        // Model turns are merged after the cap: they would otherwise crowd out the work steps the
        // cap exists to keep, and they have their own bound ([ModelTurnSteps.MAX_TURNS]).
        val turnSteps = modelTurns
            .sortedBy { it.turn }
            .take(ModelTurnSteps.MAX_TURNS)
            .map { turn ->
                ModelTurnSteps.toStep(turn.copy(
                    providerId = safeModelIdentifier(turn.providerId),
                    modelId = safeModelIdentifier(turn.modelId),
                    requestedProviderId = safeModelIdentifier(turn.requestedProviderId),
                    requestedModelId = safeModelIdentifier(turn.requestedModelId),
                    fallbackReason = null,
                ))
            }
        // Model turns do not carry execution sequence; retain their timestamp interleaving with
        // work steps while the execution-only path above remains sequence/eventId ordered.
        val merged = mergeTurnSteps(kept, turnSteps)
        val steps = merged.mapIndexed { index, step ->
            if (step.type == AgentStepType.MODEL_TURN) {
                // A model turn carries only bounded identifiers, counters and cost state (no prompt,
                // reply or tool payload). Blanking its parameters would erase provider/model/tokens.
                step.copy(stepIndex = index, inputParams = ModelTurnSteps.redactedParams(step))
            } else step.copy(
                stepIndex = index,
                name = safeIdentifier(step.name),
                inputParams = TraceContentPolicy.redactParams(step.inputParams),
                outputSummary = if (step.outputSummary.isBlank()) "" else "Output omitted (${step.outputSummary.length} chars)",
                error = step.error?.let { omittedError(step.errorCode) },
            )
        }
        // The gap marker belongs right after the first work step, wherever turns landed around it.
        val gapIndex = if (allSteps.size > kept.size) {
            kept.getOrNull(1)?.let { second -> merged.indexOfFirst { it === second } }?.takeIf { it >= 0 } ?: 1
        } else 0

        return AgentTrace(
            id = safeIdentifier(traceId?.takeIf { it.isNotBlank() } ?: executionId),
            traceId = safeIdentifier(traceId?.takeIf { it.isNotBlank() } ?: executionId),
            originalInput = PrivacyGuard.redactForTrace(userInput, AgentTraceManager.INPUT_CHARS),
            steps = steps,
            finalResult = PrivacyGuard.redactForTrace(answerText, AgentTraceManager.RESULT_CHARS),
            success = success,
            answered = terminal?.kind == ExecutionTraceKind.COMPLETED,
            timestamp = ordered.first().timestampMs,
            executionId = safeIdentifier(executionId),
            messageId = messageId,
            sessionId = safeIdentifier(sessionId),
            agentId = safeIdentifier(agentId).takeIf { it != "unknown" } ?: AgentTrace.DEFAULT_AGENT_ID,
            agentVersion = safeIdentifier(agentVersion).takeIf { it != "unknown" } ?: AgentTrace.DEFAULT_AGENT_VERSION,
            source = AgentTrace.SOURCE_CHAT,
            model = model?.let(::safeModelIdentifier),
            provider = provider?.let(::safeModelIdentifier),
            requestedModel = requestedModel?.let(::safeModelIdentifier),
            requestedProvider = requestedProvider?.let(::safeModelIdentifier),
            resolvedModel = resolvedModel?.let(::safeModelIdentifier),
            resolvedProvider = resolvedProvider?.let(::safeModelIdentifier),
            fallbackReason = fallbackReason?.let { "Fallback details omitted" },
            estimatedOutputTokens = estimatedOutputTokens,
            firstVisibleTokenLatencyMs = firstVisibleTokenLatencyMs,
            truncated = allSteps.size > kept.size,
            droppedSteps = allSteps.size - kept.size,
            droppedAtIndex = gapIndex,
            timeline = timeline,
            timelineTruncated = timelineTruncated,
            terminalKind = terminal?.kind?.name,
        )
    }

    /**
     * Inserts model turns between work steps by timestamp while leaving the work steps in their
     * source (sequence) order. Sorting everything by wall clock made a device clock change reorder
     * real events, and turns (sequence 0) used to jump in front of the whole run.
     */
    private fun mergeTurnSteps(work: List<AgentStep>, turns: List<AgentStep>): List<AgentStep> {
        if (turns.isEmpty()) return work
        val ordered = turns.sortedWith(compareBy<AgentStep> { it.timestampMs }.thenBy { it.eventId })
        val out = ArrayList<AgentStep>(work.size + ordered.size)
        var next = 0
        work.forEach { step ->
            while (next < ordered.size && ordered[next].timestampMs < step.timestampMs) {
                out += ordered[next++]
            }
            out += step
        }
        while (next < ordered.size) out += ordered[next++]
        return out
    }

    private fun omittedError(errorCode: String?): String =
        errorCode?.takeIf { it.isNotBlank() }?.let { "Error omitted (code=$it)" } ?: "Error omitted"

    private val FAILURE_STATES = setOf(ExecutionTraceStatus.FAILED, ExecutionTraceStatus.CANCELLED)
    private val FAILURE_LIFECYCLE = setOf(
        ExecutionTraceKind.TOOL_FAILED,
        ExecutionTraceKind.TOOL_UNKNOWN,
        ExecutionTraceKind.TOOL_CANCELLED,
    )

    private fun AgentStep.isFailureLike(): Boolean =
        traceStatus in FAILURE_STATES || lifecycleKinds.any { it in FAILURE_LIFECYCLE }

    /** The status a sticky failure keeps: its own failure state, or FAILED for an unknown outcome. */
    private fun AgentStep.failureStatus(): ExecutionTraceStatus =
        if (traceStatus in FAILURE_STATES) traceStatus
        else if (lifecycleKinds.contains(ExecutionTraceKind.TOOL_CANCELLED)) ExecutionTraceStatus.CANCELLED
        else ExecutionTraceStatus.FAILED

    /**
     * True only when every failure up to the terminal event was followed by an explicit
     * RECOVERING event and then a completed tool/step (or the terminal COMPLETED itself).
     * A success before the failure, or a success after it without RECOVERING, does not clear it:
     * the old rule let `tool ok, tool failed, COMPLETED` be reported as a successful run.
     */
    internal fun hasRecoveredFailures(
        events: List<ExecutionTraceEvent>,
        terminalSequence: Long,
    ): Boolean {
        // A failure is "pending" until a RECOVERING marker follows it, and "covered" until a completed
        // tool/step (or the terminal COMPLETED) follows that marker. One RECOVERING covers every failure
        // before it, so two failures handled by one recovery cycle no longer leave one of them hanging.
        var pending = 0
        var covered = 0
        events.filter { it.sequence <= terminalSequence }.forEach { event ->
            when (event.kind) {
                ExecutionTraceKind.TOOL_FAILED,
                ExecutionTraceKind.TOOL_UNKNOWN,
                ExecutionTraceKind.TOOL_CANCELLED,
                ExecutionTraceKind.APPROVAL_CANCELLED,
                ExecutionTraceKind.APPROVAL_TIMEOUT,
                ExecutionTraceKind.TIMED_OUT -> pending++
                ExecutionTraceKind.RECOVERING -> {
                    covered += pending
                    pending = 0
                }
                ExecutionTraceKind.TOOL_COMPLETED,
                ExecutionTraceKind.STEP_COMPLETED,
                ExecutionTraceKind.COMPLETED -> covered = 0
                else -> Unit
            }
        }
        return pending == 0 && covered == 0
    }

    /** Every lifecycle event is retained; action phases are folded later by actionId. */
    private fun stepFor(
        event: ExecutionTraceEvent,
        outputByActionId: Map<String, ExecutionTraceEvent> = emptyMap(),
    ): AgentStep? {
        // PLANNING is an internal admission gate; PLAN_CREATED remains the visible
        // lifecycle evidence for the user-facing trace.
        if (event.kind == ExecutionTraceKind.PLANNING) return null
        // The terminal execution record remains authoritative in AgentTrace metadata; keeping it
        // out of the work list avoids a duplicate "completed" row while all non-terminal lifecycle
        // evidence (including EXECUTION_STARTED) remains visible.
        if (event.actionId.isNullOrBlank() && event.kind == ExecutionTraceKind.COMPLETED) return null
        val (type, ok) = when (event.kind) {
            ExecutionTraceKind.EXECUTION_STARTED,
            ExecutionTraceKind.PLAN_CREATED,
            ExecutionTraceKind.REASONING_NOTE,
            ExecutionTraceKind.PLANNING,
            ExecutionTraceKind.NEXT_MODEL_REQUEST,
            ExecutionTraceKind.STEP_STARTED,
            ExecutionTraceKind.STEP_COMPLETED,
            ExecutionTraceKind.COMPLETED -> AgentStepType.TASK_STEP to (event.status == com.airi.assistant.core.ExecutionTraceStatus.COMPLETED)
            ExecutionTraceKind.TOOL_REQUESTED,
            ExecutionTraceKind.TOOL_VALIDATED,
            ExecutionTraceKind.TOOL_DISPATCHED,
            ExecutionTraceKind.TOOL_STARTED,
            ExecutionTraceKind.TOOL_OUTPUT,
            ExecutionTraceKind.TOOL_COMPLETED,
            ExecutionTraceKind.RESULT_RETURNED -> AgentStepType.TOOL to (event.status == com.airi.assistant.core.ExecutionTraceStatus.COMPLETED)
            ExecutionTraceKind.TOOL_FAILED -> AgentStepType.TOOL to false
            ExecutionTraceKind.TOOL_UNKNOWN -> AgentStepType.TOOL to false
            ExecutionTraceKind.TOOL_CANCELLED -> AgentStepType.TOOL to false
            // Policy and approval evidence is a decision, not a failure: "allow" and "waiting" must not
            // show up as errors. Only an explicit FAILED/CANCELLED status is a failed step.
            ExecutionTraceKind.POLICY_DECISION,
            ExecutionTraceKind.APPROVAL_REQUESTED,
            ExecutionTraceKind.APPROVAL_WAITING ->
                AgentStepType.TASK_STEP to (event.status != ExecutionTraceStatus.FAILED && event.status != ExecutionTraceStatus.CANCELLED)
            ExecutionTraceKind.APPROVAL_APPROVED,
            ExecutionTraceKind.APPROVAL_EXECUTED -> AgentStepType.TASK_STEP to true
            ExecutionTraceKind.APPROVAL_REJECTED,
            ExecutionTraceKind.APPROVAL_EXPIRED,
            ExecutionTraceKind.APPROVAL_DECISION_UNAVAILABLE,
            ExecutionTraceKind.APPROVAL_CANCELLED -> AgentStepType.TASK_STEP to false
            ExecutionTraceKind.APPROVAL_TIMEOUT -> AgentStepType.TASK_STEP to false
            ExecutionTraceKind.TIMED_OUT -> AgentStepType.TASK_STEP to false
            ExecutionTraceKind.CANCELLED,
            ExecutionTraceKind.FAILED -> AgentStepType.TASK_STEP to false
            ExecutionTraceKind.WAITING_FOR_APPROVAL,
            ExecutionTraceKind.RECOVERING ->
                AgentStepType.TASK_STEP to (event.status != ExecutionTraceStatus.FAILED && event.status != ExecutionTraceStatus.CANCELLED)
            ExecutionTraceKind.REFLECTING,
            ExecutionTraceKind.VERIFICATION_STARTED,
            ExecutionTraceKind.VERIFICATION_PASSED -> AgentStepType.VERIFY to (event.status == com.airi.assistant.core.ExecutionTraceStatus.COMPLETED)
            ExecutionTraceKind.VERIFICATION_FAILED -> AgentStepType.VERIFY to false
        }
        val decisionType = when (event.machineTag) {
            "decision_intent" -> AgentStepType.INTENT
            "decision_plan" -> AgentStepType.PLAN
            "decision_verify" -> AgentStepType.VERIFY
            else -> null
        }
        // For tool events `actionId` is an opaque per-call id; the readable tool name is the part of
        // the summary after "Tool completed: " / "Tool failed: " / "Tool cancelled: ".
        val toolName = if (event.machineTag == "tool_call") toolNameFrom(event.summary) else null
        // A successful tool event carries only `detail` (source and result length), which the old
        // mapping dropped; show it instead of repeating the "Tool completed" summary.
        val outputEvidence = event.outputSummary?.takeIf { it.isNotBlank() }
            ?: outputByActionId[event.actionId]?.outputSummary?.takeIf { it.isNotBlank() }
        val shownOutput = if (event.kind == ExecutionTraceKind.TOOL_OUTPUT) {
            outputEvidence ?: event.summary
        } else if (ok && toolName != null) {
            outputEvidence
                ?: event.detail?.takeIf { it.isNotBlank() }
                ?: event.summary
        } else event.summary
        return AgentStep(
            stepIndex = 0,
            type = decisionType ?: type,
            // Later phases (RESULT_RETURNED) replace earlier ones when folded, so every tool phase
            // carries the registered name; otherwise a finished action was labelled by its opaque id.
            name = event.toolName?.takeIf { (decisionType ?: type) == AgentStepType.TOOL }
                ?: toolName ?: event.actionId ?: event.machineTag ?: event.kind.name.lowercase(),
            outputSummary = PrivacyGuard.redactForTrace(shownOutput, AgentTraceManager.STEP_OUTPUT_CHARS),
            success = ok,
            error = if (event.status == com.airi.assistant.core.ExecutionTraceStatus.FAILED ||
                event.status == com.airi.assistant.core.ExecutionTraceStatus.CANCELLED
            ) {
                PrivacyGuard.redactForTrace(
                    event.detail ?: event.errorCode ?: event.summary,
                    AgentTraceManager.STEP_OUTPUT_CHARS,
                )
            } else null,
            durationMs = event.durationMs ?: 0L,
            parentId = event.parentId,
            timestampMs = event.timestampMs,
            inputParams = event.inputParams,
            eventId = event.eventId,
            actionId = event.actionId,
            traceStatus = event.status,
            lifecycleKinds = listOf(event.kind),
            sequence = event.sequence,
            errorCode = event.errorCode?.takeIf { it.matches(SAFE_ID) },
        )
    }

    private val SAFE_ID = Regex("[A-Za-z0-9_.:-]{1,80}")
    private val SAFE_MODEL_ID = Regex("[A-Za-z0-9_.:/-]{1,80}")

    private fun safeIdentifier(value: String): String = value.trim().take(80)
        .takeIf { SAFE_ID.matches(it) } ?: "unknown"

    /** Provider and model ids may be "vendor/model"; they are the only identifiers allowed a slash. */
    internal fun safeModelIdentifier(value: String): String = value.trim().take(80)
        .takeIf { SAFE_MODEL_ID.matches(it) && !it.contains("..") } ?: "unknown"

    /** Tool name from a tool lifecycle summary such as "Tool completed: write_file", or null. */
    internal fun toolNameFrom(summary: String): String? =
        summary.substringAfter(": ", "").trim().takeIf { it.isNotEmpty() && !it.contains(' ') }
}
