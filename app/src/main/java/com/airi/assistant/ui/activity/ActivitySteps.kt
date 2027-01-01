package com.airi.assistant.ui.activity

import com.airi.assistant.ui.trace.UnifiedExecutionTraceEvent
import com.airi.assistant.ui.trace.UnifiedExecutionTraceProjection
import com.airi.assistant.ui.trace.UnifiedTraceCategory

/**
 * User-facing reading of an execution trace. The trace keeps every internal phase (the run screen
 * shows them); the chat timeline shows only what the agent did, in the order it did it, and never
 * leaves a spinner running after the execution ended.
 */
enum class StepKind { SEARCH, FILE_READ, FILE_WRITE, COMMAND, TOOL, CONNECTOR, MEMORY, INTERFACE, PLAN_STEP }

enum class StepState { RUNNING, WAITING, DONE, FAILED, INTERRUPTED }

/** Why a step or a run failed, reduced to something the user can act on. */
enum class StepProblem { TIMEOUT, NETWORK, PERMISSION, INPUT, UNCONFIRMED, UNAVAILABLE, VERIFICATION, GENERIC }

enum class RunOutcome { WORKING, WAITING, DONE, DONE_WITH_ISSUES, FAILED, STOPPED }

data class ActivityStep(
    val id: String,
    val kind: StepKind,
    val state: StepState,
    val title: String,
    val durationMs: Long?,
    val problem: StepProblem?,
    val actionId: String? = null,
    val startedAtMs: Long = 0L,
)

data class ActivityTimeline(
    val steps: List<ActivityStep>,
    val outcome: RunOutcome,
    val problem: StepProblem?,
    val startedAtMs: Long = 0L,
    val endedAtMs: Long = 0L,
) {
    val planTotal: Int get() = steps.count { it.kind == StepKind.PLAN_STEP }
    val planDone: Int get() = steps.count { it.kind == StepKind.PLAN_STEP && it.state == StepState.DONE }
    /** The step the header describes while work is in progress. */
    val current: ActivityStep? get() = steps.lastOrNull { it.state == StepState.RUNNING || it.state == StepState.WAITING }
    val failedCount: Int get() = steps.count { it.state == StepState.FAILED }
}

private val INTERNAL_TAGS = setOf(
    "agent_step", "planning", "step_recovering", "next_model_request", "result_returned",
    "verification_started", "verification_passed", "verification_failed", "execution_root",
    "execution_started", "execution_completed", "execution_failed", "execution_timeout",
    "execution_cancelled", "runtime_request_accepted", "runtime_intent_decision",
)

private val LIFECYCLE_END_TAGS =
    setOf("execution_completed", "execution_failed", "execution_timeout", "execution_cancelled")

private val WRITE_MARKERS = listOf("write", "edit", "create", "save", "append", "generate")

fun buildActivityTimeline(projection: UnifiedExecutionTraceProjection, isWorking: Boolean): ActivityTimeline {
    val events = projection.events
    val end = events.lastOrNull { it.machineTag in LIFECYCLE_END_TAGS }
    val rejected = events.filter { it.machineTag == "verification_failed" }.mapNotNull { it.actionId }.toSet()
    val finished = end != null || !isWorking

    // Row ids are lazy-list keys: a repeated one would crash the list.
    val seen = HashMap<String, Int>()
    val steps = events.filter { it.isUserStep() }.map { event ->
        val repeat = seen.merge(event.eventId, 1, Int::plus)!!
        val failedCheck = event.actionId != null && event.actionId in rejected
        var state = when {
            failedCheck -> StepState.FAILED
            else -> when (event.status) {
                TaskStatus.PENDING, TaskStatus.RUNNING -> StepState.RUNNING
                TaskStatus.WAITING -> StepState.WAITING
                TaskStatus.COMPLETED -> StepState.DONE
                TaskStatus.FAILED -> StepState.FAILED
                TaskStatus.CANCELLED -> StepState.INTERRUPTED
            }
        }
        // No recorded outcome is never shown as success.
        if (finished && (state == StepState.RUNNING || state == StepState.WAITING)) state = StepState.INTERRUPTED
        ActivityStep(
            id = if (repeat == 1) event.eventId else "${event.eventId}#$repeat",
            kind = event.stepKind(),
            state = state,
            title = event.title,
            durationMs = event.durationMs?.takeIf { it >= 0L },
            problem = if (state != StepState.FAILED) null
            else if (failedCheck) StepProblem.VERIFICATION
            else problemFor(event.errorCode),
            actionId = event.actionId,
            startedAtMs = event.startedAtMs.takeIf { it > 0L } ?: event.timestampMs,
        )
    }

    val anyFailed = steps.any { it.state == StepState.FAILED }
    val outcome = when {
        end?.machineTag == "execution_cancelled" -> RunOutcome.STOPPED
        end?.machineTag == "execution_failed" || end?.machineTag == "execution_timeout" -> RunOutcome.FAILED
        end != null -> if (anyFailed) RunOutcome.DONE_WITH_ISSUES else RunOutcome.DONE
        isWorking -> if (steps.any { it.state == StepState.WAITING }) RunOutcome.WAITING else RunOutcome.WORKING
        anyFailed && steps.last().state == StepState.FAILED -> RunOutcome.FAILED
        anyFailed -> RunOutcome.DONE_WITH_ISSUES
        else -> RunOutcome.DONE
    }
    val problem = when (outcome) {
        RunOutcome.FAILED -> steps.lastOrNull { it.problem != null }?.problem ?: problemFor(end?.errorCode)
        RunOutcome.DONE_WITH_ISSUES -> steps.lastOrNull { it.problem != null }?.problem
        else -> null
    }
    val times = events.map { it.timestampMs }.filter { it > 0L }
    return ActivityTimeline(steps, outcome, problem, times.minOrNull() ?: 0L, times.maxOrNull() ?: 0L)
}

private fun UnifiedExecutionTraceEvent.isUserStep(): Boolean {
    if (machineTag?.startsWith("runtime_genui") == true) return true
    if (machineTag in INTERNAL_TAGS) return false
    return category !in setOf(UnifiedTraceCategory.MODEL, UnifiedTraceCategory.SYSTEM, UnifiedTraceCategory.PLAN)
}

private fun UnifiedExecutionTraceEvent.stepKind(): StepKind {
    if (machineTag?.startsWith("runtime_genui") == true) return StepKind.INTERFACE
    return when (category) {
        UnifiedTraceCategory.SEARCH -> StepKind.SEARCH
        UnifiedTraceCategory.FILE -> {
            val token = "${machineTag.orEmpty()} $title".lowercase()
            if (WRITE_MARKERS.any(token::contains)) StepKind.FILE_WRITE else StepKind.FILE_READ
        }
        UnifiedTraceCategory.COMMAND -> StepKind.COMMAND
        UnifiedTraceCategory.CONNECTOR -> StepKind.CONNECTOR
        UnifiedTraceCategory.MEMORY -> StepKind.MEMORY
        UnifiedTraceCategory.TASK -> StepKind.PLAN_STEP
        else -> StepKind.TOOL
    }
}

/** Maps a machine error code to a user problem. The raw code is never shown in the chat. */
fun problemFor(errorCode: String?): StepProblem {
    val code = errorCode?.lowercase().orEmpty()
    fun has(vararg parts: String) = parts.any(code::contains)
    return when {
        has("timeout", "timed_out") -> StepProblem.TIMEOUT
        has("network", "offline", "unreachable", "connection", "http", "dns") -> StepProblem.NETWORK
        has("permission", "denied", "forbidden", "policy", "approval", "unauthorized") -> StepProblem.PERMISSION
        has("invalid", "validation", "argument", "malformed", "schema") -> StepProblem.INPUT
        has("unknown") -> StepProblem.UNCONFIRMED
        has("unavailable", "not_found", "not_configured", "not_connected", "disabled") -> StepProblem.UNAVAILABLE
        has("verification") -> StepProblem.VERIFICATION
        else -> StepProblem.GENERIC
    }
}

/** Consecutive steps the agent took after saying one thing; folded and unfolded together. */
data class StepGroup(val id: String, val steps: List<ActivityStep>) {
    val failedCount: Int get() = steps.count { it.state == StepState.FAILED }
}

/** A new group starts at the first step and at every step the agent introduced with words. */
fun groupSteps(steps: List<ActivityStep>, introduced: Set<String>): List<StepGroup> {
    val groups = mutableListOf<MutableList<ActivityStep>>()
    steps.forEach { step ->
        if (groups.isEmpty() || step.id in introduced) groups.add(mutableListOf(step)) else groups.last().add(step)
    }
    return groups.map { StepGroup(it.first().id, it) }
}

/** What a group header counts. Several kinds read as "tools" to the user. */
enum class GroupKind { SEARCH, READ, WRITE, COMMAND, TOOL, PLAN }

/** How many steps of each kind a group holds, in the order the kinds first happened. */
fun groupCounts(steps: List<ActivityStep>): List<Pair<GroupKind, Int>> = steps
    .groupingBy {
        when (it.kind) {
            StepKind.SEARCH -> GroupKind.SEARCH
            StepKind.FILE_READ -> GroupKind.READ
            StepKind.FILE_WRITE -> GroupKind.WRITE
            StepKind.COMMAND -> GroupKind.COMMAND
            StepKind.PLAN_STEP -> GroupKind.PLAN
            StepKind.TOOL, StepKind.CONNECTOR, StepKind.MEMORY, StepKind.INTERFACE -> GroupKind.TOOL
        }
    }
    .eachCount()
    .toList()
