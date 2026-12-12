package com.airi.assistant.core

/**
 * Phase 1 §1.3. The single event shape every durable projection will be built from.
 *
 * Inspired by CloudEvents (stable id, type, source, spec version) and OpenTelemetry (trace correlation),
 * but it is AIRI's lifecycle model: task/run/step identity is first class and [traceId] is only a
 * correlation key, never a replacement for the task journal.
 *
 * Nothing here writes to storage. The writer arrives in phase 2; until then this type is produced by
 * [CanonicalEventMapper] from the three legacy shapes (ExecutionTraceEvent, AgentEvent,
 * AgentRunEventEntity) so their equivalence can be proven by tests.
 *
 * Rules (see [validate]):
 *  - [eventId] is stable: re-sending the same logical event yields the same id.
 *  - Events that belong to a task carry [taskId]; run events [taskRunId]; step events [stepId];
 *    tool/approval events share one [actionId] across request, start and result.
 *  - [sequence] is assigned by the database inside the task scope. A mapper never invents one; the
 *    legacy per-execution counter is kept separately in [sourceSequence].
 *  - [parentId] is containment (tree structure); [causationId] is "what made this happen".
 */
data class CanonicalTaskEvent(
    val eventId: String,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    /** `namespace.name`, see [CanonicalEventType]. */
    val eventType: String,
    val taskId: String? = null,
    val taskRunId: String? = null,
    val stepId: String? = null,
    val executionId: String? = null,
    val traceId: String? = null,
    val messageId: Long? = null,
    val parentId: String? = null,
    val causationId: String? = null,
    val actionId: String? = null,
    /** Registered tool identity shared by request, approval, output, terminal and verification events. */
    val toolName: String? = null,
    /** DB-assigned, task-scoped, strictly increasing. Null until a writer stores the event. */
    val sequence: Long? = null,
    val occurredAt: Long,
    val recordedAt: Long,
    val payloadRef: String? = null,
    /** Redacted, bounded preview only; never a raw prompt, tool argument or provider payload. */
    val payloadPreview: String? = null,
    /** Which legacy/live source produced the event, e.g. `execution_trace`. */
    val source: String = SOURCE_UNSPECIFIED,
    /** The source's own ordering counter (per execution or per run); not comparable across sources. */
    val sourceSequence: Long? = null,
) {
    /**
     * Structural validation. [requireScopeFields] enforces the "task/run/step/action identity" rules for
     * live events; legacy records pass `false` because the missing identity cannot be recovered.
     */
    fun validate(requireScopeFields: Boolean = true): List<CanonicalEventViolation> {
        val out = LinkedHashSet<CanonicalEventViolation>()
        if (eventId.isBlank() || eventId.length > MAX_EVENT_ID_CHARS || eventId.any { it.isWhitespace() || it.isISOControl() }) {
            out += CanonicalEventViolation.EVENT_ID_INVALID
        }
        if (schemaVersion < MIN_READABLE_SCHEMA_VERSION || schemaVersion > CURRENT_SCHEMA_VERSION) {
            out += CanonicalEventViolation.UNSUPPORTED_SCHEMA_VERSION
        }
        if (!CanonicalEventType.isWellFormed(eventType)) out += CanonicalEventViolation.EVENT_TYPE_INVALID

        val ids = listOf(taskId, taskRunId, stepId, executionId, traceId, actionId)
        if (ids.any { it != null && !AgentExecutionIdentity.isWellFormedId(it) } ||
            (parentId != null && !AgentExecutionIdentity.isWellFormedId(parentId)) ||
            (causationId != null && !AgentExecutionIdentity.isWellFormedId(causationId))
        ) {
            out += CanonicalEventViolation.MALFORMED_IDENTIFIER
        }
        if (messageId != null && messageId <= 0L) out += CanonicalEventViolation.NON_POSITIVE_MESSAGE_ID
        if (toolName != null && !toolName.matches(Regex("[A-Za-z0-9_.:-]{1,80}"))) {
            out += CanonicalEventViolation.TOOL_NAME_INVALID
        }
        if (sequence != null && sequence < 1L) out += CanonicalEventViolation.INVALID_SEQUENCE
        if (occurredAt < 0L || recordedAt < 0L) out += CanonicalEventViolation.NEGATIVE_TIMESTAMP
        if (parentId != null && parentId == eventId) out += CanonicalEventViolation.PARENT_IS_SELF
        if (causationId != null && causationId == eventId) out += CanonicalEventViolation.CAUSATION_IS_SELF
        if (taskRunId != null && taskId == null) out += CanonicalEventViolation.RUN_WITHOUT_TASK
        if (traceId != null && (traceId == taskId || traceId == taskRunId || traceId == stepId || traceId == executionId)) {
            out += CanonicalEventViolation.TRACE_ID_COLLIDES_WITH_OTHER_IDENTITY
        }
        if ((payloadPreview?.length ?: 0) > MAX_PAYLOAD_PREVIEW_CHARS) out += CanonicalEventViolation.PAYLOAD_PREVIEW_TOO_LONG
        if ((payloadRef?.length ?: 0) > MAX_PAYLOAD_REF_CHARS) out += CanonicalEventViolation.PAYLOAD_REF_TOO_LONG

        if (requireScopeFields) {
            val required = CanonicalEventType.requiredScope(eventType)
            if (RequiredScope.TASK in required && taskId == null) out += CanonicalEventViolation.TASK_ID_REQUIRED
            if (RequiredScope.TASK_RUN in required && taskRunId == null) out += CanonicalEventViolation.TASK_RUN_ID_REQUIRED
            if (RequiredScope.STEP in required && stepId == null) out += CanonicalEventViolation.STEP_ID_REQUIRED
            if (RequiredScope.ACTION in required && actionId == null) out += CanonicalEventViolation.ACTION_ID_REQUIRED
        }
        return out.toList()
    }

    /**
     * An event inside a task scope must agree with that scope. Any non-null field that differs from
     * [expected] is a contradiction, and the event must not be stored.
     */
    fun validateAgainst(expected: AgentExecutionIdentity): List<CanonicalEventViolation> {
        val out = LinkedHashSet<CanonicalEventViolation>()
        if (taskId != null && taskId != expected.taskId) out += CanonicalEventViolation.CONFLICTING_TASK_ID
        if (taskRunId != null && expected.taskRunId != null && taskRunId != expected.taskRunId) {
            out += CanonicalEventViolation.CONFLICTING_TASK_RUN_ID
        }
        if (stepId != null && expected.stepId != null && stepId != expected.stepId) {
            out += CanonicalEventViolation.CONFLICTING_STEP_ID
        }
        if (executionId != null && expected.executionId != null && executionId != expected.executionId) {
            out += CanonicalEventViolation.CONFLICTING_EXECUTION_ID
        }
        if (traceId != null && expected.traceId != null && traceId != expected.traceId) {
            out += CanonicalEventViolation.CONFLICTING_TRACE_ID
        }
        if (messageId != null && expected.messageId != null && messageId != expected.messageId) {
            out += CanonicalEventViolation.CONFLICTING_MESSAGE_ID
        }
        return out.toList()
    }

    /** The identity this event claims, or null when it has no task scope. */
    fun identityOrNull(sessionId: String): AgentExecutionIdentity? = taskId?.let {
        AgentExecutionIdentity(
            taskId = it,
            taskRunId = taskRunId,
            stepId = stepId,
            executionId = executionId,
            traceId = traceId,
            messageId = messageId,
            sessionId = sessionId,
        )
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MIN_READABLE_SCHEMA_VERSION = 1
        const val MAX_EVENT_ID_CHARS = 256
        const val MAX_PAYLOAD_PREVIEW_CHARS = 500
        const val MAX_PAYLOAD_REF_CHARS = 256
        const val SOURCE_UNSPECIFIED = "unspecified"
        const val SOURCE_EXECUTION_TRACE = "execution_trace"
        const val SOURCE_AGENT_EVENT = "agent_event"
        const val SOURCE_AGENT_RUN_EVENT = "agent_run_event"
    }
}

enum class CanonicalEventViolation {
    EVENT_ID_INVALID,
    UNSUPPORTED_SCHEMA_VERSION,
    EVENT_TYPE_INVALID,
    MALFORMED_IDENTIFIER,
    NON_POSITIVE_MESSAGE_ID,
    INVALID_SEQUENCE,
    NEGATIVE_TIMESTAMP,
    PARENT_IS_SELF,
    CAUSATION_IS_SELF,
    RUN_WITHOUT_TASK,
    TRACE_ID_COLLIDES_WITH_OTHER_IDENTITY,
    PAYLOAD_PREVIEW_TOO_LONG,
    PAYLOAD_REF_TOO_LONG,
    TASK_ID_REQUIRED,
    TASK_RUN_ID_REQUIRED,
    STEP_ID_REQUIRED,
    ACTION_ID_REQUIRED,
    TOOL_NAME_INVALID,
    CONFLICTING_TASK_ID,
    CONFLICTING_TASK_RUN_ID,
    CONFLICTING_STEP_ID,
    CONFLICTING_EXECUTION_ID,
    CONFLICTING_TRACE_ID,
    CONFLICTING_MESSAGE_ID,
}

enum class RequiredScope { TASK, TASK_RUN, STEP, ACTION }

/** Governing events must never be lost; display events may be merged or dropped under pressure (§2.2). */
enum class EventDurability { GOVERNING, DISPLAY }

/**
 * Event type names: `namespace.name`, lower case. The namespace says which model produced it
 * (`execution` = live trace lifecycle, `task` = durable task timeline, `model` = ModelTurn,
 * `genui` = generative UI). Types are never reused with a different meaning.
 */
object CanonicalEventType {
    const val NS_EXECUTION = "execution"
    const val NS_TASK = "task"
    const val NS_MODEL = "model"
    const val NS_GENUI = "genui"

    /** A model call recorded through ExecutionStatusBus.recordModelTurn. */
    const val MODEL_TURN_RECORDED = "model.turn_recorded"

    /** AgentEvent types that never had an exact ExecutionTraceKind. */
    const val INTENT_RESOLVED = "$NS_EXECUTION.intent_resolved"
    const val TOOLS_EXPOSED = "$NS_EXECUTION.tools_exposed"
    const val SKILL_LOADED = "$NS_EXECUTION.skill_loaded"

    private val DISPLAY_ONLY_TYPES = setOf(MODEL_TURN_RECORDED, INTENT_RESOLVED, TOOLS_EXPOSED, SKILL_LOADED)

    private val NAME_PATTERN = Regex("^[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*$")

    fun isWellFormed(type: String): Boolean = NAME_PATTERN.matches(type)

    fun namespaceOf(type: String): String = type.substringBefore('.')

    fun fromTraceKind(kind: ExecutionTraceKind): String = "$NS_EXECUTION.${kind.name.lowercase()}"

    /** Inverse of [fromTraceKind]; null for any other type. */
    fun traceKindOrNull(type: String): ExecutionTraceKind? {
        if (namespaceOf(type) != NS_EXECUTION) return null
        val name = type.substringAfter('.').uppercase()
        return ExecutionTraceKind.entries.firstOrNull { it.name == name }
    }

    /** A legacy AgentEvent/AgentRun row type that has no exact lifecycle kind. */
    fun legacy(rawType: String): String {
        val cleaned = rawType.lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_').ifEmpty { "unknown" }
        return "$NS_EXECUTION.legacy_${cleaned.take(48)}"
    }

    /**
     * Unknown types are GOVERNING on purpose: when in doubt, keep the event.
     */
    fun durability(type: String): EventDurability {
        if (type in DISPLAY_ONLY_TYPES) return EventDurability.DISPLAY
        val kind = traceKindOrNull(type) ?: return EventDurability.GOVERNING
        return when (kind) {
            ExecutionTraceKind.PLANNING,
            ExecutionTraceKind.PLAN_CREATED,
            ExecutionTraceKind.REASONING_NOTE,
            ExecutionTraceKind.REFLECTING,
            ExecutionTraceKind.TOOL_OUTPUT,
            ExecutionTraceKind.VERIFICATION_STARTED -> EventDurability.DISPLAY

            ExecutionTraceKind.EXECUTION_STARTED,
            ExecutionTraceKind.STEP_STARTED,
            ExecutionTraceKind.STEP_COMPLETED,
            ExecutionTraceKind.TOOL_REQUESTED,
            ExecutionTraceKind.TOOL_VALIDATED,
            ExecutionTraceKind.TOOL_DISPATCHED,
            ExecutionTraceKind.TOOL_STARTED,
            ExecutionTraceKind.TOOL_COMPLETED,
            ExecutionTraceKind.TOOL_FAILED,
            ExecutionTraceKind.TOOL_UNKNOWN,
            ExecutionTraceKind.TOOL_CANCELLED,
            ExecutionTraceKind.RESULT_RETURNED,
            ExecutionTraceKind.NEXT_MODEL_REQUEST,
            ExecutionTraceKind.VERIFICATION_PASSED,
            ExecutionTraceKind.VERIFICATION_FAILED,
            ExecutionTraceKind.WAITING_FOR_APPROVAL,
            ExecutionTraceKind.POLICY_DECISION,
            ExecutionTraceKind.APPROVAL_REQUESTED,
            ExecutionTraceKind.APPROVAL_WAITING,
            ExecutionTraceKind.APPROVAL_APPROVED,
            ExecutionTraceKind.APPROVAL_REJECTED,
            ExecutionTraceKind.APPROVAL_EXPIRED,
            ExecutionTraceKind.APPROVAL_EXECUTED,
            ExecutionTraceKind.APPROVAL_DECISION_UNAVAILABLE,
            ExecutionTraceKind.APPROVAL_CANCELLED,
            ExecutionTraceKind.APPROVAL_TIMEOUT,
            ExecutionTraceKind.TIMED_OUT,
            ExecutionTraceKind.RECOVERING,
            ExecutionTraceKind.COMPLETED,
            ExecutionTraceKind.FAILED,
            ExecutionTraceKind.CANCELLED -> EventDurability.GOVERNING
        }
    }

    /**
     * Identity a live event of this type must carry. Mirrors what ExecutionTraceBuffer already enforces
     * for actionId, and adds the step/run/task rules of the plan. Legacy `legacy_*` types require nothing.
     */
    fun requiredScope(type: String): Set<RequiredScope> {
        val kind = traceKindOrNull(type)
        if (kind != null) {
            return when (kind) {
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
                ExecutionTraceKind.APPROVAL_DECISION_UNAVAILABLE -> setOf(RequiredScope.ACTION)

                ExecutionTraceKind.STEP_STARTED,
                ExecutionTraceKind.STEP_COMPLETED -> setOf(RequiredScope.STEP)

                else -> emptySet()
            }
        }
        return when {
            namespaceOf(type) == NS_TASK -> {
                val name = type.substringAfter('.')
                buildSet {
                    add(RequiredScope.TASK)
                    if (name.startsWith("run_")) add(RequiredScope.TASK_RUN)
                    if (name.startsWith("step_")) { add(RequiredScope.TASK_RUN); add(RequiredScope.STEP) }
                }
            }
            namespaceOf(type) == NS_GENUI -> setOf(RequiredScope.TASK)
            else -> emptySet()
        }
    }
}
