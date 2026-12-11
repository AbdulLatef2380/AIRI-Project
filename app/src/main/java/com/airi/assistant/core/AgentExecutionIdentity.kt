package com.airi.assistant.core

/**
 * Phase 1 §1.2. One canonical identity for everything the agent lifecycle does, with one meaning per field.
 *
 * | field             | meaning                                                          |
 * |-------------------|------------------------------------------------------------------|
 * | taskId            | the task for its whole life                                      |
 * | taskRunId         | one run of that task (DurableTask.currentRunId / TaskRun.id)     |
 * | stepId            | a plan step inside the run                                       |
 * | executionId       | one concrete execution/operation inside the step                 |
 * | traceId           | W3C Trace Context id correlating app, provider and services      |
 * | messageId         | the chat message the execution belongs to                        |
 * | sessionId         | the chat session                                                 |
 * | parent*           | the parent task/run/execution of a child operation               |
 *
 * Existing fields named `runId` do NOT all mean [taskRunId]; see [LegacyRunIdSemantics]. This class is
 * never filled from a legacy `runId` without going through [AgentExecutionIdentityResolver].
 *
 * Identity exists only for task-scoped work. Application diagnostics that follow no task carry no
 * identity; they are not forced to invent one.
 */
data class AgentExecutionIdentity(
    val taskId: String,
    val taskRunId: String? = null,
    val stepId: String? = null,
    val executionId: String? = null,
    val traceId: String? = null,
    val messageId: Long? = null,
    val sessionId: String,
    val parentTaskId: String? = null,
    val parentTaskRunId: String? = null,
    val parentExecutionId: String? = null,
) {
    /** Empty list means the identity is valid under [policy]. Never throws. */
    fun validate(policy: IdentityPolicy = IdentityPolicy.STRICT): List<IdentityViolation> {
        val out = LinkedHashSet<IdentityViolation>()
        val strict = policy == IdentityPolicy.STRICT

        if (taskId.isBlank()) out += IdentityViolation.TASK_ID_BLANK
        if (strict && sessionId.isBlank()) out += IdentityViolation.SESSION_ID_BLANK

        val required = listOf(taskId)
        val optional = listOf(taskRunId, stepId, executionId, traceId, parentTaskId, parentTaskRunId, parentExecutionId)
        if (required.any { it.isNotBlank() && !isWellFormedId(it) } ||
            optional.any { it != null && !isWellFormedId(it) } ||
            (sessionId.isNotEmpty() && !isWellFormedId(sessionId))
        ) {
            out += IdentityViolation.MALFORMED_IDENTIFIER
        }
        if (messageId != null && messageId <= 0L) out += IdentityViolation.NON_POSITIVE_MESSAGE_ID

        if (parentTaskRunId != null && parentTaskId == null) out += IdentityViolation.PARENT_RUN_WITHOUT_PARENT_TASK
        if (parentTaskId != null && parentTaskId == taskId) out += IdentityViolation.SELF_PARENT_TASK
        if (parentTaskRunId != null && parentTaskRunId == taskRunId) out += IdentityViolation.SELF_PARENT_TASK_RUN
        if (parentExecutionId != null && parentExecutionId == executionId) out += IdentityViolation.SELF_PARENT_EXECUTION

        if (traceId != null) {
            if (strict && !isW3cTraceId(traceId)) out += IdentityViolation.TRACE_ID_NOT_W3C
            if (traceId == taskId || traceId == taskRunId || traceId == stepId || traceId == executionId) {
                out += IdentityViolation.TRACE_ID_COLLIDES_WITH_OTHER_IDENTITY
            }
        }

        if (strict) {
            if (taskRunId != null && taskRunId == taskId) out += IdentityViolation.TASK_RUN_ALIASES_TASK
            if (executionId != null && executionId == taskId) out += IdentityViolation.EXECUTION_ALIASES_TASK
            if (executionId != null && taskRunId != null && executionId == taskRunId) {
                out += IdentityViolation.EXECUTION_ALIASES_TASK_RUN
            }
        }
        return out.toList()
    }

    /** Aliased id pairs that older producers wrote on purpose; reported, never silently rewritten. */
    fun aliasGaps(): Set<IdentityGap> {
        val out = LinkedHashSet<IdentityGap>()
        if (taskRunId != null && taskRunId == taskId) out += IdentityGap.ALIASED_TASK_RUN_AND_TASK
        if (executionId != null && executionId == taskId) out += IdentityGap.ALIASED_EXECUTION_AND_TASK
        if (executionId != null && taskRunId != null && executionId == taskRunId) {
            out += IdentityGap.ALIASED_EXECUTION_AND_TASK_RUN
        }
        return out
    }

    companion object {
        const val MAX_ID_CHARS = 160
        private val ID_PATTERN = Regex("^[^\\s\\p{Cntrl}]{1,$MAX_ID_CHARS}$")
        private val W3C_TRACE_ID = Regex("^[0-9a-f]{32}$")

        fun isWellFormedId(value: String): Boolean = ID_PATTERN.matches(value)

        /** 32 lowercase hex digits and not all zero, as in the W3C Trace Context `trace-id`. */
        fun isW3cTraceId(value: String): Boolean =
            W3C_TRACE_ID.matches(value) && value.any { it != '0' }
    }
}

/** How hard [AgentExecutionIdentity.validate] checks. */
enum class IdentityPolicy {
    /** New canonical writes: no aliasing between task/run/execution, W3C trace id, session required. */
    STRICT,

    /** Reading legacy records: documented aliasing and blank sessions are accepted; contradictions are not. */
    LEGACY_TOLERANT,
}

enum class IdentityViolation {
    TASK_ID_BLANK,
    SESSION_ID_BLANK,
    MALFORMED_IDENTIFIER,
    NON_POSITIVE_MESSAGE_ID,
    PARENT_RUN_WITHOUT_PARENT_TASK,
    SELF_PARENT_TASK,
    SELF_PARENT_TASK_RUN,
    SELF_PARENT_EXECUTION,
    TRACE_ID_NOT_W3C,
    TRACE_ID_COLLIDES_WITH_OTHER_IDENTITY,
    TASK_RUN_ALIASES_TASK,
    EXECUTION_ALIASES_TASK,
    EXECUTION_ALIASES_TASK_RUN,
}

/** A part of the identity that legacy data could not give us. Recorded instead of inventing a value. */
enum class IdentityGap {
    /** The record names a taskId but no run. */
    TASK_RUN_ID_ABSENT,
    SESSION_ID_ABSENT,
    /** A run id is present but no task owns it, so it cannot be trusted as a taskRunId. */
    ORPHAN_RUN_ID_WITHOUT_TASK,
    ALIASED_TASK_RUN_AND_TASK,
    ALIASED_EXECUTION_AND_TASK,
    ALIASED_EXECUTION_AND_TASK_RUN,
    /** Legacy run-table rows carry no taskId/taskRunId at all. */
    LEGACY_RUN_ROW_WITHOUT_TASK_IDENTITY,
    /** The execution id could not be recovered for a legacy row (no owning run row). */
    EXECUTION_ID_UNRECOVERABLE,
}

sealed interface IdentityResolution {
    val gaps: Set<IdentityGap>

    data class Resolved(
        val identity: AgentExecutionIdentity,
        override val gaps: Set<IdentityGap>,
    ) : IdentityResolution

    /** A diagnostic/direct execution with no task. This is a valid state, not an error. */
    data class NoTaskScope(override val gaps: Set<IdentityGap>) : IdentityResolution

    data class Rejected(
        val violations: List<IdentityViolation>,
        override val gaps: Set<IdentityGap>,
    ) : IdentityResolution
}

/**
 * What each existing field called `runId` actually means. Keep this next to the identity so nobody
 * "fixes" one of them to `taskRunId` without proof.
 */
object LegacyRunIdSemantics {
    /** ExecutionTraceEvent.runId, AgentEvent.runId, ExecutionGovernanceAudit.runId, DurableOperation.runId. */
    const val TRACE_EVENT_RUN_ID = "durable task run id (may alias taskId/executionId for ProductionAgentOrchestrator)"

    /** AgentRunEntity.id and AgentRunEventEntity.runId: the app-local trace header id `trace-<executionId>` or an AgentTrace UUID. */
    const val AGENT_RUN_TABLE_RUN_ID = "app-local trace header id; NOT a taskRunId and NOT a W3C trace id"

    /** `runId = traceId` arguments of UniversalRuntimeTrace calls made by AgentLoop (traceId = "trace-<executionId>"). */
    const val RUNTIME_TRACE_RUN_ID = "app-local trace header id passed through a parameter named runId"

    /** AgentRunMapper.traceIdForExecution is the only place that mints the header id for live rows. */
    const val LIVE_HEADER_PREFIX = "trace-"
}

/** Counts legacy identity gaps so lost identity is measurable. Holds counters only, never ids. */
object LegacyIdentityGaps {
    private val counters = java.util.concurrent.ConcurrentHashMap<IdentityGap, java.util.concurrent.atomic.AtomicLong>()

    fun record(gaps: Set<IdentityGap>) {
        gaps.forEach { counters.computeIfAbsent(it) { java.util.concurrent.atomic.AtomicLong() }.incrementAndGet() }
    }

    fun snapshot(): Map<IdentityGap, Long> = counters.mapValues { it.value.get() }

    fun reset() = counters.clear()
}

object AgentExecutionIdentityResolver {

    fun fromTraceEvent(event: ExecutionTraceEvent, policy: IdentityPolicy): IdentityResolution =
        resolve(
            taskId = event.taskId,
            runId = event.runId,
            stepId = event.stepId,
            executionId = event.executionId,
            messageId = event.messageId,
            sessionId = event.sessionId,
            policy = policy,
        )

    fun fromAgentEvent(event: AgentEvent, policy: IdentityPolicy): IdentityResolution =
        resolve(
            taskId = event.taskId,
            runId = event.runId,
            stepId = event.stepId,
            executionId = event.executionId,
            messageId = event.messageId,
            sessionId = event.sessionId,
            policy = policy,
        )

    /**
     * [runId] is a legacy `runId` known to be a durable task run id (trace/agent event semantics).
     * It is trusted only together with a task id; alone it is reported as an orphan, not promoted.
     */
    fun resolve(
        taskId: String?,
        runId: String?,
        stepId: String?,
        executionId: String?,
        messageId: Long?,
        sessionId: String?,
        policy: IdentityPolicy,
    ): IdentityResolution {
        val task = taskId?.takeIf { it.isNotBlank() }
        val run = runId?.takeIf { it.isNotBlank() }
        if (task == null) {
            val gaps = if (run != null) setOf(IdentityGap.ORPHAN_RUN_ID_WITHOUT_TASK) else emptySet()
            return IdentityResolution.NoTaskScope(gaps)
        }
        val session = sessionId.orEmpty()
        val identity = AgentExecutionIdentity(
            taskId = task,
            taskRunId = run,
            stepId = stepId?.takeIf { it.isNotBlank() },
            executionId = executionId?.takeIf { it.isNotBlank() },
            traceId = null, // legacy producers have no W3C trace id; "trace-<execution>" is not one
            messageId = messageId?.takeIf { it > 0L },
            sessionId = session,
        )
        val gaps = LinkedHashSet<IdentityGap>()
        if (run == null) gaps += IdentityGap.TASK_RUN_ID_ABSENT
        if (session.isEmpty()) gaps += IdentityGap.SESSION_ID_ABSENT
        gaps += identity.aliasGaps()
        val violations = identity.validate(policy)
        return if (violations.isEmpty()) {
            IdentityResolution.Resolved(identity, gaps)
        } else {
            IdentityResolution.Rejected(violations, gaps)
        }
    }
}
