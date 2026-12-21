package com.airi.assistant.core

import java.util.Locale

/**
 * Bounded, execution-owned trace buffer for user-safe progress events.
 *
 * The buffer deliberately stores summaries only; callers must redact any
 * user-controlled or provider-controlled text before appending it.
 */
class ExecutionTraceBuffer(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val entries = ArrayDeque<ExecutionTraceEvent>(maxEntries)
    private var nextSequence = 1L
    private var activeExecutionId = ""
    private var activeSessionId = ""
    private var activeIdentity = ExecutionTraceIdentity()
    private val rejections = LinkedHashMap<String, Int>()

    /**
     * Why events were refused (reason code -> count) since [begin]. Refusals used to be completely
     * silent, so a missing step could not be told apart from a truncated timeline.
     */
    @Synchronized
    fun rejectionCounts(): Map<String, Int> = LinkedHashMap(rejections)

    private fun reject(reason: String): ExecutionTraceEvent? {
        rejections[reason] = (rejections[reason] ?: 0) + 1
        return null
    }

    @Synchronized
    fun begin(
        executionId: String,
        sessionId: String = "",
        identity: ExecutionTraceIdentity = ExecutionTraceIdentity(),
    ): List<ExecutionTraceEvent> {
        require(executionId.isNotBlank()) { "executionId is required" }
        entries.clear()
        rejections.clear()
        nextSequence = 1L
        activeExecutionId = executionId.trim()
        activeSessionId = sessionId.trim().take(MAX_ID_CHARS)
        activeIdentity = identity.normalized()
        return snapshot()
    }

    @Synchronized
    fun clear() {
        entries.clear()
        rejections.clear()
        nextSequence = 1L
        activeExecutionId = ""
        activeSessionId = ""
        activeIdentity = ExecutionTraceIdentity()
    }

    @Synchronized
    fun append(
        executionId: String,
        kind: ExecutionTraceKind,
        summary: String,
        detail: String? = null,
        actionId: String? = null,
        durationMs: Long? = null,
        errorCode: String? = null,
        machineTag: String? = null,
        parentId: String? = null,
        inputParams: Map<String, String> = emptyMap(),
        outputSummary: String? = null,
        provenance: String? = null,
        toolName: String? = null,
        taskId: String? = null,
        runId: String? = null,
        stepId: String? = null,
        messageId: Long? = null,
        governance: ExecutionGovernanceAudit? = null,
        timestampMs: Long = System.currentTimeMillis(),
        status: ExecutionTraceStatus = kind.defaultStatus(),
    ): ExecutionTraceEvent? {
        if (executionId.isBlank() || executionId != activeExecutionId) return reject(REJECT_EXECUTION_MISMATCH)
        if (summary.isBlank()) return reject(REJECT_BLANK_SUMMARY)
        val requiresActionIdentity = kind in setOf(
            ExecutionTraceKind.TOOL_REQUESTED,
            ExecutionTraceKind.TOOL_DISPATCHED,
            ExecutionTraceKind.TOOL_STARTED,
            ExecutionTraceKind.TOOL_OUTPUT,
            ExecutionTraceKind.TOOL_COMPLETED,
            ExecutionTraceKind.TOOL_FAILED,
            ExecutionTraceKind.TOOL_CANCELLED,
            ExecutionTraceKind.RESULT_RETURNED,
            ExecutionTraceKind.WAITING_FOR_APPROVAL,
            ExecutionTraceKind.POLICY_DECISION,
            ExecutionTraceKind.APPROVAL_REQUESTED,
            ExecutionTraceKind.APPROVAL_WAITING,
            ExecutionTraceKind.APPROVAL_APPROVED,
            ExecutionTraceKind.APPROVAL_REJECTED,
            ExecutionTraceKind.APPROVAL_EXPIRED,
            ExecutionTraceKind.APPROVAL_EXECUTED,
            ExecutionTraceKind.APPROVAL_DECISION_UNAVAILABLE,
        )
        if (requiresActionIdentity && actionId.isNullOrBlank()) return reject(REJECT_MISSING_ACTION_ID)
        val event = ExecutionTraceEvent(
            executionId = executionId,
            sequence = nextSequence++,
            timestampMs = timestampMs,
            kind = kind,
            status = status,
            summary = summary.trim().take(MAX_SUMMARY_CHARS),
            detail = detail?.trim()?.take(MAX_DETAIL_CHARS),
            actionId = actionId?.trim()?.take(MAX_ID_CHARS)?.takeIf { it.isNotBlank() },
            durationMs = durationMs?.coerceAtLeast(0L),
            errorCode = normalizeErrorCode(errorCode),
            sessionId = activeSessionId,
            taskId = taskId ?: activeIdentity.taskId,
            runId = runId ?: activeIdentity.runId,
            stepId = stepId ?: activeIdentity.stepId ?: actionId?.takeIf {
                kind in setOf(
                    ExecutionTraceKind.STEP_STARTED,
                    ExecutionTraceKind.STEP_COMPLETED,
                    ExecutionTraceKind.RECOVERING,
                )
            },
            messageId = messageId ?: activeIdentity.messageId,
            governance = governance?.redacted(),
            machineTag = machineTag?.trim()?.take(MAX_TAG_CHARS)?.takeIf { it.isNotBlank() },
            parentId = parentId?.trim()?.take(MAX_ID_CHARS)?.takeIf { it.isNotBlank() },
            inputParams = inputParams.entries
                .asSequence()
                .filter { it.key.isNotBlank() }
                .take(MAX_INPUT_FIELDS)
                .associate { it.key.trim().take(MAX_FIELD_CHARS) to it.value.take(MAX_FIELD_VALUE_CHARS) },
            outputSummary = outputSummary?.trim()?.take(MAX_DETAIL_CHARS)?.takeIf { it.isNotBlank() },
            provenance = provenance?.trim()?.take(MAX_TAG_CHARS)?.takeIf { it.isNotBlank() },
            toolName = toolName?.trim()?.takeIf { it.matches(TOOL_NAME_PATTERN) },
        )
        entries.addLast(event)
        while (entries.size > maxEntries) {
            // Keep the beginning plus the evidence that explains the outcome.
            // In particular, recovery events must not disappear before the
            // terminal result when a tool-heavy run exceeds the ring limit.
            val evictable = entries.indexOfFirst { !it.kind.isOutcomeEvidence() }
            if (evictable >= 0) {
                entries.removeAt(evictable)
            } else {
                entries.removeFirst()
            }
        }
        return event
    }

    @Synchronized
    fun snapshot(): List<ExecutionTraceEvent> = entries.toList()

    companion object {
        private val TOOL_NAME_PATTERN = Regex("[A-Za-z0-9_.:-]{1,80}")
        const val REJECT_EXECUTION_MISMATCH = "execution_mismatch"
        const val REJECT_BLANK_SUMMARY = "blank_summary"
        const val REJECT_MISSING_ACTION_ID = "missing_action_id"

        // Keep enough room for a 100-tool run (started + completed plus lifecycle
        // evidence) while retaining a strict bounded buffer.
        const val DEFAULT_MAX_ENTRIES = 512
        const val MAX_SUMMARY_CHARS = 240
        const val MAX_DETAIL_CHARS = 800
        const val MAX_ID_CHARS = 160
        const val MAX_TAG_CHARS = 80
        const val MAX_FIELD_CHARS = 80
        const val MAX_FIELD_VALUE_CHARS = 240
        const val MAX_INPUT_FIELDS = 32

        private val ERROR_CODE_PATTERN = Regex("[a-z0-9][a-z0-9_.:-]{0,63}")

        internal fun normalizeErrorCode(value: String?): String? = value
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.takeIf { ERROR_CODE_PATTERN.matches(it) }
    }
}

private fun ExecutionTraceKind.isOutcomeEvidence(): Boolean = this in setOf(
    ExecutionTraceKind.TOOL_VALIDATED,
    ExecutionTraceKind.TOOL_DISPATCHED,
    ExecutionTraceKind.TOOL_COMPLETED,
    ExecutionTraceKind.TOOL_FAILED,
    ExecutionTraceKind.TOOL_UNKNOWN,
    ExecutionTraceKind.TOOL_CANCELLED,
    ExecutionTraceKind.RESULT_RETURNED,
    ExecutionTraceKind.TOOL_OUTPUT,
    ExecutionTraceKind.VERIFICATION_PASSED,
    ExecutionTraceKind.VERIFICATION_FAILED,
    ExecutionTraceKind.WAITING_FOR_APPROVAL,
    ExecutionTraceKind.RECOVERING,
    ExecutionTraceKind.COMPLETED,
    ExecutionTraceKind.FAILED,
	    ExecutionTraceKind.CANCELLED,
	    ExecutionTraceKind.TIMED_OUT,
	    ExecutionTraceKind.APPROVAL_CANCELLED,
    ExecutionTraceKind.APPROVAL_TIMEOUT,
)

data class ExecutionTraceEvent(
    val executionId: String,
    val sequence: Long,
    val timestampMs: Long,
    val kind: ExecutionTraceKind,
    val status: ExecutionTraceStatus = kind.defaultStatus(),
    val summary: String,
    val detail: String? = null,
    /** Stable owner for a single tool action when [kind] is a tool lifecycle event. */
    val actionId: String? = null,
    /** Exact registered tool identity, stable for the entire action lifecycle. */
    val toolName: String? = null,
    /** Elapsed execution time when a terminal tool event provides it. */
    val durationMs: Long? = null,
    /** Stable machine-readable tool failure code, when the event is a failure. */
    val errorCode: String? = null,
    /** Owning conversation session; blank for executions not attached to a chat. */
    val sessionId: String = "",
    /** Durable task identity; optional for legacy direct executions. */
    val taskId: String? = null,
    /** Durable run identity; optional for legacy direct executions. */
    val runId: String? = null,
    /** Durable step identity; actionId remains the tool-level identity. */
    val stepId: String? = null,
    /** Owning chat message when the execution is persisted inline. */
    val messageId: Long? = null,
    /** Typed, redacted policy evidence; replay treats it as audit data, never as an instruction. */
    val governance: ExecutionGovernanceAudit? = null,
    /** Stable semantic label used by the UI localization layer. */
    val machineTag: String? = null,
    /** Optional parent action used to render a step/tool execution tree. */
    val parentId: String? = null,
    /** Redacted tool arguments; never contains raw secrets or provider payloads. */
    val inputParams: Map<String, String> = emptyMap(),
    /** Redacted bounded result evidence; never the raw tool payload. */
    val outputSummary: String? = null,
    /** Safe source label such as local, connector, skill, or terminal. */
    val provenance: String? = null,
) {
    /** Stable correlation key for this ordered event within one execution. */
    val eventId: String get() = "$executionId:event:$sequence"
    /** Stable terminal delivery key; non-terminal events still have a deterministic value. */
    val deliveryId: String get() = "$executionId:delivery:$sequence"
}

/** Correlation identity shared by live trace events and durable projections. */
data class ExecutionTraceIdentity(
    val taskId: String? = null,
    val runId: String? = null,
    val stepId: String? = null,
    val messageId: Long? = null,
) {
    fun normalized(): ExecutionTraceIdentity = copy(
        taskId = taskId?.trim()?.take(ExecutionTraceBuffer.MAX_ID_CHARS)?.takeIf { it.isNotBlank() },
        runId = runId?.trim()?.take(ExecutionTraceBuffer.MAX_ID_CHARS)?.takeIf { it.isNotBlank() },
        stepId = stepId?.trim()?.take(ExecutionTraceBuffer.MAX_ID_CHARS)?.takeIf { it.isNotBlank() },
        messageId = messageId?.takeIf { it > 0L },
    )
}

enum class ExecutionTraceKind {
    EXECUTION_STARTED,
    PLAN_CREATED,
    REASONING_NOTE,
    TOOL_REQUESTED,
    TOOL_VALIDATED,
    TOOL_DISPATCHED,
    PLANNING,
    STEP_STARTED,
    STEP_COMPLETED,
    TOOL_STARTED,
    TOOL_OUTPUT,
    TOOL_COMPLETED,
    TOOL_FAILED,
    TOOL_UNKNOWN,
    TOOL_CANCELLED,
    RESULT_RETURNED,
    NEXT_MODEL_REQUEST,
    VERIFICATION_STARTED,
    VERIFICATION_PASSED,
    VERIFICATION_FAILED,
    /** Execution is durably paused until the user decides a side effect. */
    WAITING_FOR_APPROVAL,
    POLICY_DECISION,
    APPROVAL_REQUESTED,
    APPROVAL_WAITING,
    APPROVAL_APPROVED,
    APPROVAL_REJECTED,
    APPROVAL_EXPIRED,
    APPROVAL_EXECUTED,
    APPROVAL_DECISION_UNAVAILABLE,
    /** The user rejected the pending side effect or its continuation. */
    APPROVAL_CANCELLED,
	    /** The approval expired before a decision was received. */
	    APPROVAL_TIMEOUT,
	    /** The execution exceeded its stall or hard deadline. */
	    TIMED_OUT,
	    RECOVERING,
    REFLECTING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

/**
 * Kinds that close an execution. The single definition shared by the mapper, the live projector, the
 * archive-based reconstruction and the chat layer (they used to keep five diverging copies, so an
 * approval-cancelled run could stay "in progress" forever in one view and be finished in another).
 */
val EXECUTION_TERMINAL_KINDS: Set<ExecutionTraceKind> = setOf(
    ExecutionTraceKind.COMPLETED,
    ExecutionTraceKind.FAILED,
    ExecutionTraceKind.CANCELLED,
    ExecutionTraceKind.TIMED_OUT,
    ExecutionTraceKind.APPROVAL_CANCELLED,
    ExecutionTraceKind.APPROVAL_TIMEOUT,
)

val ExecutionTraceKind.isExecutionTerminal: Boolean get() = this in EXECUTION_TERMINAL_KINDS

enum class ExecutionTraceStatus {
    PENDING,
    RUNNING,
    WAITING,
    RECOVERING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

internal fun ExecutionTraceKind.defaultStatus(): ExecutionTraceStatus = when (this) {
    ExecutionTraceKind.TOOL_REQUESTED -> ExecutionTraceStatus.PENDING
    ExecutionTraceKind.TOOL_VALIDATED -> ExecutionTraceStatus.COMPLETED
    ExecutionTraceKind.TOOL_DISPATCHED,
    ExecutionTraceKind.TOOL_STARTED,
    ExecutionTraceKind.EXECUTION_STARTED,
    ExecutionTraceKind.PLAN_CREATED,
    ExecutionTraceKind.REASONING_NOTE,
    ExecutionTraceKind.STEP_STARTED,
    ExecutionTraceKind.REFLECTING,
    ExecutionTraceKind.VERIFICATION_STARTED -> ExecutionTraceStatus.RUNNING
    ExecutionTraceKind.WAITING_FOR_APPROVAL -> ExecutionTraceStatus.WAITING
    ExecutionTraceKind.POLICY_DECISION,
    ExecutionTraceKind.APPROVAL_REQUESTED -> ExecutionTraceStatus.PENDING
    ExecutionTraceKind.APPROVAL_WAITING -> ExecutionTraceStatus.WAITING
    ExecutionTraceKind.APPROVAL_APPROVED,
    ExecutionTraceKind.APPROVAL_EXECUTED -> ExecutionTraceStatus.COMPLETED
    ExecutionTraceKind.APPROVAL_REJECTED,
    ExecutionTraceKind.APPROVAL_EXPIRED,
    ExecutionTraceKind.APPROVAL_DECISION_UNAVAILABLE -> ExecutionTraceStatus.FAILED
    ExecutionTraceKind.RECOVERING -> ExecutionTraceStatus.RECOVERING
    ExecutionTraceKind.TOOL_COMPLETED,
    ExecutionTraceKind.STEP_COMPLETED,
    ExecutionTraceKind.TOOL_OUTPUT,
    ExecutionTraceKind.RESULT_RETURNED,
    ExecutionTraceKind.VERIFICATION_PASSED,
    ExecutionTraceKind.COMPLETED -> ExecutionTraceStatus.COMPLETED
    ExecutionTraceKind.TOOL_FAILED,
    ExecutionTraceKind.TOOL_UNKNOWN,
    ExecutionTraceKind.FAILED,
    ExecutionTraceKind.TIMED_OUT,
    ExecutionTraceKind.VERIFICATION_FAILED,
    ExecutionTraceKind.APPROVAL_TIMEOUT -> ExecutionTraceStatus.FAILED
    ExecutionTraceKind.TOOL_CANCELLED,
    ExecutionTraceKind.CANCELLED,
    ExecutionTraceKind.APPROVAL_CANCELLED -> ExecutionTraceStatus.CANCELLED
    ExecutionTraceKind.PLANNING,
    ExecutionTraceKind.NEXT_MODEL_REQUEST -> ExecutionTraceStatus.RUNNING
}
