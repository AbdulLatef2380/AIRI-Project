package com.airi.assistant.agent.durable

/** Monotonic elapsed-time source. Never use wall-clock time for deadlines. */
fun interface ExecutionClock { fun nowMs(): Long }

object SystemExecutionClock : ExecutionClock {
    override fun nowMs(): Long = System.nanoTime() / 1_000_000L
}

/** Stable task deadline plus a bounded run deadline. A new run may replace only runDeadlineAtMs. */
data class ExecutionDeadline(
    val taskDeadlineAtMs: Long = Long.MAX_VALUE,
    val runDeadlineAtMs: Long = Long.MAX_VALUE,
) {
    init {
        require(taskDeadlineAtMs >= 0L || taskDeadlineAtMs == Long.MAX_VALUE)
        require(runDeadlineAtMs >= 0L || runDeadlineAtMs == Long.MAX_VALUE)
    }

    fun expired(nowMs: Long): BudgetPauseReason? = when {
        nowMs >= taskDeadlineAtMs -> BudgetPauseReason.TASK_DEADLINE_REACHED
        nowMs >= runDeadlineAtMs -> BudgetPauseReason.RUN_BUDGET_EXHAUSTED
        else -> null
    }

    /** Continuation preserves the original task deadline and starts one fresh bounded run. */
    fun startNextRun(nowMs: Long, runDurationMs: Long): ExecutionDeadline = copy(
        runDeadlineAtMs = if (runDurationMs == Long.MAX_VALUE) Long.MAX_VALUE
        else nowMs + runDurationMs.coerceAtLeast(0L),
    )
}

/** Independent, persisted limits for a task and one bounded execution run. */
data class ExecutionBudget(
    val decisionCycles: Int = 128,
    val toolOperations: Int = 256,
    val retries: Int = 8,
    val tokens: Long = 64_000L,
    val costMicros: Long = 0L,
    /** Absolute monotonic deadline when supplied by the runtime. */
    val taskDeadlineMs: Long = Long.MAX_VALUE,
    /** Absolute monotonic deadline for this bounded run. */
    val runDeadlineMs: Long = Long.MAX_VALUE,
    val hardDecisionCycleCeiling: Int = 200,
) {
    init {
        require(decisionCycles >= 0 && toolOperations >= 0 && retries >= 0)
        require(tokens >= 0 && costMicros >= 0)
        require(hardDecisionCycleCeiling >= 1)
    }

    fun deadline(): ExecutionDeadline = ExecutionDeadline(taskDeadlineMs, runDeadlineMs)

    fun guard(usage: ExecutionUsage, nowMs: Long): BudgetPauseReason? = when {
        nowMs >= taskDeadlineMs -> BudgetPauseReason.TASK_DEADLINE_REACHED
        nowMs >= runDeadlineMs -> BudgetPauseReason.RUN_BUDGET_EXHAUSTED
        usage.decisionCycles >= hardDecisionCycleCeiling || usage.decisionCycles >= decisionCycles -> BudgetPauseReason.RUN_BUDGET_EXHAUSTED
        usage.toolOperations >= toolOperations -> BudgetPauseReason.TOOL_OPERATION_BUDGET_EXHAUSTED
        usage.retries >= retries -> BudgetPauseReason.TOOL_RETRY_BUDGET_EXHAUSTED
        tokens > 0 && usage.tokens >= tokens -> BudgetPauseReason.TASK_TOKEN_BUDGET_EXHAUSTED
        costMicros > 0 && usage.costMicros >= costMicros -> BudgetPauseReason.TASK_COST_BUDGET_EXHAUSTED
        else -> null
    }

    /** A completed final model turn may reach the decision ceiling; all other limits still apply. */
    fun guardAfterCompletedDecision(usage: ExecutionUsage, nowMs: Long): BudgetPauseReason? = when {
        nowMs >= taskDeadlineMs -> BudgetPauseReason.TASK_DEADLINE_REACHED
        nowMs >= runDeadlineMs -> BudgetPauseReason.RUN_BUDGET_EXHAUSTED
        usage.toolOperations >= toolOperations -> BudgetPauseReason.TOOL_OPERATION_BUDGET_EXHAUSTED
        usage.retries >= retries -> BudgetPauseReason.TOOL_RETRY_BUDGET_EXHAUSTED
        tokens > 0 && usage.tokens >= tokens -> BudgetPauseReason.TASK_TOKEN_BUDGET_EXHAUSTED
        costMicros > 0 && usage.costMicros >= costMicros -> BudgetPauseReason.TASK_COST_BUDGET_EXHAUSTED
        else -> null
    }

    fun consumeDecision(usage: ExecutionUsage) = usage.copy(decisionCycles = usage.decisionCycles + 1)
    fun consumeTool(usage: ExecutionUsage) = usage.copy(toolOperations = usage.toolOperations + 1)
    fun consumeRetry(usage: ExecutionUsage) = usage.copy(retries = usage.retries + 1)
    fun consumeTokens(usage: ExecutionUsage, count: Long) = usage.copy(tokens = usage.tokens + count.coerceAtLeast(0))
    fun consumeCost(usage: ExecutionUsage, micros: Long) = usage.copy(costMicros = usage.costMicros + micros.coerceAtLeast(0))
}

data class ExecutionUsage(
    val decisionCycles: Int = 0,
    val toolOperations: Int = 0,
    val retries: Int = 0,
    val tokens: Long = 0L,
    val costMicros: Long = 0L,
)

/** Run-owned accounting; callers deliberately do not reset this on retry/resume. */
class ExecutionBudgetTracker(
    val budget: ExecutionBudget,
    private val clock: ExecutionClock = SystemExecutionClock,
    initialUsage: ExecutionUsage = ExecutionUsage(),
) {
    @Volatile var usage: ExecutionUsage = initialUsage
        private set
    @Synchronized fun beforeDecision(): BudgetPauseReason? = before { usage = budget.consumeDecision(usage) }
    @Synchronized fun beforeTool(): BudgetPauseReason? = before { usage = budget.consumeTool(usage) }
    @Synchronized fun beforeRetry(): BudgetPauseReason? = before { usage = budget.consumeRetry(usage) }
    /** Record model usage once a response is available; callers may persist [usage] across runs. */
    @Synchronized fun recordModelUsage(tokens: Long, costMicros: Long = 0L): BudgetPauseReason? {
        usage = budget.consumeCost(budget.consumeTokens(usage, tokens), costMicros)
        return budget.guard(usage, clock.nowMs())
    }
    /** Accounts a response from the final reserved decision without discarding that response. */
    @Synchronized fun recordFinalModelUsage(tokens: Long, costMicros: Long = 0L): BudgetPauseReason? {
        usage = budget.consumeCost(budget.consumeTokens(usage, tokens), costMicros)
        return budget.guardAfterCompletedDecision(usage, clock.nowMs())
    }
    fun check(): BudgetPauseReason? = budget.guard(usage, clock.nowMs())
    private fun before(consume: () -> Unit): BudgetPauseReason? {
        val reason = budget.guard(usage, clock.nowMs())
        if (reason == null) consume()
        return reason
    }
}

enum class InferencePhase {
    WAITING_FIRST_TOKEN,
    STREAMING,
    TOOL_EXECUTION,
    EXTERNAL_PENDING,
    NETWORK_WAIT,
    PROVIDER_WAIT,
    IDLE,
}

data class WatchdogSnapshot(
    val phase: InferencePhase,
    val lastProgressAtMs: Long,
    val externalPending: Boolean,
)

/** Cooperative phase-aware watchdog; external/provider waits are never false stalls. */
class ProgressWatchdog(private val idleTimeoutMs: Long) {
    init { require(idleTimeoutMs > 0L) }
    private var lastProgressMs: Long = Long.MIN_VALUE
    private var phase: InferencePhase = InferencePhase.IDLE
    private var externalPending = false

    @Synchronized fun enter(next: InferencePhase, nowMs: Long) {
        phase = next
        externalPending = next == InferencePhase.EXTERNAL_PENDING ||
            next == InferencePhase.NETWORK_WAIT || next == InferencePhase.PROVIDER_WAIT
        lastProgressMs = nowMs
    }

    @Synchronized fun markProgress(nowMs: Long) { lastProgressMs = nowMs }

    @Synchronized fun snapshot(): WatchdogSnapshot = WatchdogSnapshot(phase, lastProgressMs, externalPending)

    @Synchronized fun isStalled(nowMs: Long, externalPending: Boolean = this.externalPending): Boolean =
        !externalPending && lastProgressMs != Long.MIN_VALUE && nowMs - lastProgressMs >= idleTimeoutMs
}

/** Independent guards for repeated calls and no-progress loops. */
class ExecutionLoopGuard(
    private val maxIdenticalCalls: Int = 2,
    private val maxNoProgressTurns: Int = 3,
) {
    private val identicalCalls = LinkedHashMap<String, Int>()
    private var noProgressTurns = 0
    private var lastProgressFingerprint: String? = null

    fun observeCall(fingerprint: String): Boolean {
        val count = (identicalCalls[fingerprint] ?: 0) + 1
        identicalCalls[fingerprint] = count
        return count <= maxIdenticalCalls
    }

    fun observeTurn(progressFingerprint: String): Boolean {
        if (progressFingerprint == lastProgressFingerprint) noProgressTurns++ else noProgressTurns = 0
        lastProgressFingerprint = progressFingerprint
        return noProgressTurns < maxNoProgressTurns
    }

    fun reset() {
        identicalCalls.clear()
        noProgressTurns = 0
        lastProgressFingerprint = null
    }
}
