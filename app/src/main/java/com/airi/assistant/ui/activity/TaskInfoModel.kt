package com.airi.assistant.ui.activity

import com.airi.assistant.ai.agent.trace.AgentStepType
import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.ai.agent.trace.CostState
import com.airi.assistant.ai.agent.trace.ModelTurnSteps
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.ExecutionTraceStatus
import java.math.BigDecimal

/*
 * Task information is a projection of the persisted agent trace (the same records the run log shows),
 * scoped to one chat session. Work is classified by the registered tool name and counted once per
 * actionId; event prose is never parsed.
 */

enum class TaskActionKind { WEB, COMMAND, CONNECTOR, FILE, OTHER }

enum class TaskActionOutcome { RUNNING, WAITING, SUCCEEDED, FAILED, CANCELLED, UNKNOWN }

enum class TaskRunState { RUNNING, COMPLETED, COMPLETED_WITH_ERRORS, FAILED, CANCELLED, TIMED_OUT, INTERRUPTED }

data class TaskAction(
    val runId: String,
    val actionId: String,
    val tool: String,
    val kind: TaskActionKind,
    val outcome: TaskActionOutcome,
    val startedAtMs: Long,
    val durationMs: Long? = null,
    val errorCode: String? = null,
    val executionId: String = "",
    /** What the tool acted on (query, page, command, file name). Kept on device only, never in the trace. */
    val target: String? = null,
)

private val TaskAction.isOpen: Boolean
    get() = outcome == TaskActionOutcome.RUNNING || outcome == TaskActionOutcome.WAITING

/** Everything task information needs from one run; small enough to outlive the trace retention cap. */
data class TaskRunRecord(
    val run: TaskRun,
    val sessionId: String,
    val executionId: String,
    val messageId: Long? = null,
    val actions: List<TaskAction> = emptyList(),
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val tokensEstimated: Boolean = false,
    val billedByCurrency: Map<String, String> = emptyMap(),
    val estimatedByCurrency: Map<String, String> = emptyMap(),
    val unpricedTurns: Int = 0,
    val truncated: Boolean = false,
) {
    val key: String get() = executionId.ifBlank { run.id }
}

/** A task title from what the agent said before the step: its first sentence, without Markdown. */
fun narrationTitle(narration: String?): String? = narration
    ?.lineSequence()
    ?.map { line -> line.trim().trimStart('#', '-', '>', ' ').replace("*", "").replace("`", "") }
    ?.firstOrNull { it.isNotBlank() }
    ?.split(Regex("(?<=[.!?؟。])\\s+"), limit = 2)
    ?.first()
    ?.trimEnd('.', ':', '。', ' ')
    ?.take(90)
    ?.takeIf { it.isNotBlank() }

fun targetKey(executionId: String, actionId: String): String = "$executionId|$actionId"

data class TaskRun(
    val id: String,
    val title: String,
    val state: TaskRunState,
    val startedAtMs: Long,
    /** Null while the run is still going; its duration is then measured against the clock. */
    val finishedAtMs: Long?,
) {
    fun durationMs(nowMs: Long): Long = ((finishedAtMs ?: nowMs) - startedAtMs).coerceAtLeast(0L)
}

/** A file the task produced. [runId] is null when no run can be tied to it. */
data class TaskFile(val name: String, val atMs: Long, val runId: String? = null, val id: String? = null)

data class TaskSummary(
    /** Newest first. */
    val runs: List<TaskRun> = emptyList(),
    /** Oldest first. */
    val actions: List<TaskAction> = emptyList(),
    val artifacts: List<TaskFile> = emptyList(),
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val tokensEstimated: Boolean = false,
    val billedByCurrency: Map<String, String> = emptyMap(),
    val estimatedByCurrency: Map<String, String> = emptyMap(),
    val unpricedTurns: Int = 0,
    /** Part of the history was evicted by retention limits, so counts are a lower bound. */
    val truncated: Boolean = false,
) {
    val isEmpty: Boolean get() = runs.isEmpty() && artifacts.isEmpty()
    val isRunning: Boolean get() = runs.any { it.state == TaskRunState.RUNNING }
    val createdAtMs: Long? get() = runs.minOfOrNull { it.startedAtMs }

    /** Working time: the sum of run durations, not the wall clock between the first and last message. */
    fun workingMs(nowMs: Long): Long = runs.sumOf { it.durationMs(nowMs) }

    /** Each tool action is one background task. Newest first. */
    val runningActions: List<TaskAction>
        get() = actions.filter { it.isOpen }.asReversed()

    val finishedActions: List<TaskAction>
        get() = actions.filterNot { it.isOpen }.asReversed()

    fun actionsOf(kind: TaskActionKind): List<TaskAction> = actions.filter { it.kind == kind }

    /**
     * Files written through a tool that succeeded; they are not artifacts, so nothing is counted twice.
     * Rewrites of one file count once (the latest). A write whose name was not kept counts on its own.
     */
    val writtenFiles: List<TaskAction>
        get() = actionsOf(TaskActionKind.FILE)
            .filter { it.outcome == TaskActionOutcome.SUCCEEDED }
            .asReversed()
            .distinctBy { it.target ?: targetKey(it.executionId, it.actionId) }
            .asReversed()

    val fileCount: Int get() = artifacts.size + writtenFiles.size
}

// Skills reach the loop as "skill_<id>" tools, so the web and connector ones are listed here.
private val WEB_TOOLS = setOf("web_search", "fetch_url", "open_url", "browser_agent", "skill_web_search", "skill_website_reader")
private val CONNECTOR_SKILL_TOOLS = setOf(
    "skill_gmail_assistant", "skill_drive_search", "skill_github_guardian", "skill_calendar_events",
    "skill_telegram_messenger",
)
private val COMMAND_TOOLS = setOf("terminal_execute")
private val FILE_TOOLS = setOf("write_file")

fun taskActionKind(tool: String): TaskActionKind = when {
    tool in WEB_TOOLS -> TaskActionKind.WEB
    tool in COMMAND_TOOLS -> TaskActionKind.COMMAND
    tool in FILE_TOOLS -> TaskActionKind.FILE
    tool.startsWith("connector_") || tool in CONNECTOR_SKILL_TOOLS -> TaskActionKind.CONNECTOR
    else -> TaskActionKind.OTHER
}

private val TOOL_KINDS = setOf(
    ExecutionTraceKind.TOOL_REQUESTED,
    ExecutionTraceKind.TOOL_VALIDATED,
    ExecutionTraceKind.TOOL_DISPATCHED,
    ExecutionTraceKind.TOOL_STARTED,
    ExecutionTraceKind.TOOL_OUTPUT,
    ExecutionTraceKind.TOOL_COMPLETED,
    ExecutionTraceKind.TOOL_FAILED,
    ExecutionTraceKind.TOOL_UNKNOWN,
    ExecutionTraceKind.TOOL_CANCELLED,
    ExecutionTraceKind.RESULT_RETURNED,
)

fun taskRunRecord(trace: AgentTrace): TaskRunRecord {
    var inputTokens = 0L
    var outputTokens = 0L
    var estimated = false
    var unpriced = 0
    val billed = mutableMapOf<String, BigDecimal>()
    val approximate = mutableMapOf<String, BigDecimal>()
    trace.steps.filter { it.type == AgentStepType.MODEL_TURN }.forEach { step ->
        val turn = ModelTurnSteps.view(step) ?: return@forEach
        inputTokens += turn.promptTokens ?: 0
        outputTokens += turn.outputTokens ?: 0
        if (turn.usageSource?.contains("estimat", ignoreCase = true) == true) estimated = true
        val cost = turn.cost
        val amount = cost?.amount?.toBigDecimalOrNull()
        val currency = cost?.currency
        if (amount == null || currency == null) {
            unpriced++
        } else {
            val bucket = if (cost?.state == CostState.BILLED) billed else approximate
            bucket[currency] = (bucket[currency] ?: BigDecimal.ZERO).add(amount)
        }
    }
    return TaskRunRecord(
        run = TaskRun(
            id = trace.id,
            title = trace.originalInput,
            state = runState(trace),
            startedAtMs = trace.timestamp,
            finishedAtMs = if (trace.inProgress) null else finishedAt(trace),
        ),
        sessionId = trace.sessionId,
        executionId = trace.executionId,
        messageId = trace.messageId,
        actions = actionsIn(trace),
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        tokensEstimated = estimated,
        billedByCurrency = billed.plain(),
        estimatedByCurrency = approximate.plain(),
        unpricedTurns = unpriced,
        truncated = trace.truncated || trace.timelineTruncated,
    )
}

private fun Map<String, BigDecimal>.plain() = mapValues { it.value.stripTrailingZeros().toPlainString() }

fun summarizeTask(
    traces: List<AgentTrace>,
    sessionId: String,
    artifacts: List<TaskFile> = emptyList(),
    history: Collection<TaskRunRecord> = emptyList(),
    targets: Map<String, String> = emptyMap(),
): TaskSummary {
    if (sessionId.isBlank()) return TaskSummary()
    val records = LinkedHashMap<String, TaskRunRecord>()
    history.filter { it.sessionId == sessionId }.forEach { records[it.key] = it }
    // A live snapshot and its final record can briefly coexist: keep one record per execution,
    // preferring the finished one and then the one with more evidence. Live traces replace history.
    traces
        .filter { it.sessionId == sessionId }
        .groupBy { it.executionId.ifBlank { it.id } }
        .forEach { (key, same) ->
            val best = same.maxWith(compareBy<AgentTrace>({ !it.inProgress }, { it.timeline.size }, { it.steps.size }))
            records[key] = taskRunRecord(best)
        }
    val scoped = records.values.sortedBy { it.run.startedAtMs }

    fun total(pick: (TaskRunRecord) -> Map<String, String>): Map<String, String> =
        scoped.flatMap { pick(it).entries }
            .groupBy({ it.key }, { it.value.toBigDecimalOrNull() ?: BigDecimal.ZERO })
            .mapValues { (_, amounts) -> amounts.fold(BigDecimal.ZERO) { a, b -> a.add(b) } }
            .plain()

    return TaskSummary(
        runs = scoped.map { it.run }.asReversed(),
        actions = scoped.flatMap { it.actions }
            .map { it.copy(target = targets[targetKey(it.executionId, it.actionId)]) }
            .sortedBy { it.startedAtMs },
        artifacts = artifacts.sortedBy { it.atMs },
        inputTokens = scoped.sumOf { it.inputTokens },
        outputTokens = scoped.sumOf { it.outputTokens },
        tokensEstimated = scoped.any { it.tokensEstimated },
        billedByCurrency = total { it.billedByCurrency },
        estimatedByCurrency = total { it.estimatedByCurrency },
        unpricedTurns = scoped.sumOf { it.unpricedTurns },
        truncated = scoped.any { it.truncated },
    )
}

private fun runState(trace: AgentTrace): TaskRunState = when {
    trace.inProgress -> TaskRunState.RUNNING
    trace.terminalKind == "CANCELLED" || trace.terminalKind == "APPROVAL_CANCELLED" -> TaskRunState.CANCELLED
    trace.terminalKind == "TIMED_OUT" || trace.terminalKind == "APPROVAL_TIMEOUT" -> TaskRunState.TIMED_OUT
    trace.terminalKind == "FAILED" -> TaskRunState.FAILED
    trace.terminalKind == "INTERRUPTED" -> TaskRunState.INTERRUPTED
    trace.success -> TaskRunState.COMPLETED
    trace.answered -> TaskRunState.COMPLETED_WITH_ERRORS
    else -> TaskRunState.FAILED
}

private fun finishedAt(trace: AgentTrace): Long = maxOf(
    trace.timestamp,
    trace.timeline.maxOfOrNull { it.timestampMs } ?: 0L,
    trace.steps.maxOfOrNull { it.timestampMs } ?: 0L,
)

private data class ActionEvent(
    val kind: ExecutionTraceKind,
    val status: ExecutionTraceStatus,
    val atMs: Long,
    val durationMs: Long?,
    val errorCode: String?,
)

private fun actionsIn(trace: AgentTrace): List<TaskAction> {
    val events = LinkedHashMap<String, MutableList<ActionEvent>>()
    val tools = HashMap<String, String>()
    fun add(actionId: String, tool: String, event: ActionEvent) {
        tools[actionId] = tool
        events.getOrPut(actionId) { mutableListOf() }.add(event)
    }
    trace.timeline.forEach { event ->
        val actionId = event.actionId ?: return@forEach
        val tool = event.toolName ?: return@forEach
        if (event.kind !in TOOL_KINDS) return@forEach
        add(actionId, tool, ActionEvent(event.kind, event.status, event.timestampMs, event.durationMs, event.errorCode))
    }
    // Records saved without their source timeline (size budget) still carry the folded steps.
    if (trace.timeline.isEmpty()) {
        trace.steps.filter { it.type == AgentStepType.TOOL }.forEach { step ->
            val actionId = step.actionId ?: return@forEach
            step.lifecycleKinds.forEach { kind ->
                add(actionId, step.name, ActionEvent(kind, step.traceStatus, step.timestampMs, step.durationMs, step.errorCode))
            }
        }
    }
    // Actions whose latest event still waits for the person (approval events may carry no tool name).
    val waiting = trace.timeline.filter { it.actionId != null }
        .groupBy { it.actionId }
        .filterValues { it.last().status == ExecutionTraceStatus.WAITING }
        .keys
    return events.map { (actionId, list) ->
        val kinds = list.map { it.kind }.toSet()
        // Failure evidence wins over any later success-looking phase.
        val outcome = when {
            ExecutionTraceKind.TOOL_FAILED in kinds -> TaskActionOutcome.FAILED
            ExecutionTraceKind.TOOL_CANCELLED in kinds -> TaskActionOutcome.CANCELLED
            ExecutionTraceKind.TOOL_UNKNOWN in kinds -> TaskActionOutcome.UNKNOWN
            ExecutionTraceKind.TOOL_COMPLETED in kinds -> TaskActionOutcome.SUCCEEDED
            list.any { it.status == ExecutionTraceStatus.FAILED } -> TaskActionOutcome.FAILED
            trace.inProgress && actionId in waiting -> TaskActionOutcome.WAITING
            trace.inProgress -> TaskActionOutcome.RUNNING
            else -> TaskActionOutcome.UNKNOWN
        }
        val tool = tools.getValue(actionId)
        TaskAction(
            runId = trace.id,
            actionId = actionId,
            tool = tool,
            kind = taskActionKind(tool),
            outcome = outcome,
            startedAtMs = list.minOf { it.atMs },
            durationMs = list.mapNotNull { it.durationMs }.maxOrNull()?.takeIf { it > 0L },
            errorCode = list.mapNotNull { it.errorCode }.lastOrNull(),
            executionId = trace.executionId,
        )
    }
}
