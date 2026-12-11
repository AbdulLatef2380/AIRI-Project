package com.airi.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalTaskEventTest {
    private fun event(
        type: String = "execution.completed",
        block: CanonicalTaskEvent.() -> CanonicalTaskEvent = { this },
    ) = CanonicalTaskEvent(eventId = "e:event:1", eventType = type, occurredAt = 1L, recordedAt = 2L).block()

    @Test
    fun minimalEventIsValid() {
        assertTrue(event().validate().isEmpty())
    }

    @Test
    fun runCannotExistWithoutItsTask() {
        assertTrue(CanonicalEventViolation.RUN_WITHOUT_TASK in event { copy(taskRunId = "run") }.validate())
    }

    @Test
    fun scopeFieldsAreRequiredPerEventType() {
        val tool = CanonicalEventType.fromTraceKind(ExecutionTraceKind.TOOL_STARTED)
        assertTrue(CanonicalEventViolation.ACTION_ID_REQUIRED in event(tool).validate())
        assertTrue(event(tool) { copy(actionId = "a1") }.validate().isEmpty())
        val step = CanonicalEventType.fromTraceKind(ExecutionTraceKind.STEP_COMPLETED)
        assertTrue(CanonicalEventViolation.STEP_ID_REQUIRED in event(step).validate())
        assertEquals(
            setOf(CanonicalEventViolation.TASK_ID_REQUIRED, CanonicalEventViolation.TASK_RUN_ID_REQUIRED, CanonicalEventViolation.STEP_ID_REQUIRED),
            event("task.step_started").validate().toSet(),
        )
        assertEquals(
            setOf(CanonicalEventViolation.TASK_ID_REQUIRED, CanonicalEventViolation.TASK_RUN_ID_REQUIRED),
            event("task.run_started").validate().toSet(),
        )
        assertEquals(listOf(CanonicalEventViolation.TASK_ID_REQUIRED), event("genui.requested").validate())
        // Legacy records are not forced to carry what they never had.
        assertTrue(event(tool).validate(requireScopeFields = false).isEmpty())
    }

    @Test
    fun everyToolAndApprovalKindRequiresAnActionLikeTheTraceBufferDoes() {
        val withAction = ExecutionTraceKind.entries.filter {
            RequiredScope.ACTION in CanonicalEventType.requiredScope(CanonicalEventType.fromTraceKind(it))
        }
        assertTrue(ExecutionTraceKind.TOOL_REQUESTED in withAction)
        assertTrue(ExecutionTraceKind.APPROVAL_EXECUTED in withAction)
        assertFalse(ExecutionTraceKind.COMPLETED in withAction)
        assertFalse(ExecutionTraceKind.APPROVAL_CANCELLED in withAction) // buffer does not require it either
    }

    @Test
    fun sequenceIsDatabaseOwnedAndMustBePositive() {
        assertTrue(CanonicalEventViolation.INVALID_SEQUENCE in event { copy(sequence = 0L) }.validate())
        assertTrue(event { copy(sequence = 1L) }.validate().isEmpty())
    }

    @Test
    fun eventShapeRulesAreEnforced() {
        assertTrue(CanonicalEventViolation.EVENT_ID_INVALID in event { copy(eventId = "has space") }.validate())
        assertTrue(CanonicalEventViolation.EVENT_TYPE_INVALID in event("Execution.Completed").validate())
        assertTrue(CanonicalEventViolation.EVENT_TYPE_INVALID in event("nonamespace").validate())
        assertTrue(CanonicalEventViolation.UNSUPPORTED_SCHEMA_VERSION in event { copy(schemaVersion = 2) }.validate())
        assertTrue(CanonicalEventViolation.UNSUPPORTED_SCHEMA_VERSION in event { copy(schemaVersion = 0) }.validate())
        assertTrue(CanonicalEventViolation.PARENT_IS_SELF in event { copy(parentId = eventId) }.validate())
        assertTrue(CanonicalEventViolation.CAUSATION_IS_SELF in event { copy(causationId = eventId) }.validate())
        assertTrue(CanonicalEventViolation.NEGATIVE_TIMESTAMP in event { copy(occurredAt = -1L) }.validate())
        assertTrue(CanonicalEventViolation.NON_POSITIVE_MESSAGE_ID in event { copy(messageId = 0L) }.validate())
        assertTrue(
            CanonicalEventViolation.PAYLOAD_PREVIEW_TOO_LONG in
                event { copy(payloadPreview = "x".repeat(CanonicalTaskEvent.MAX_PAYLOAD_PREVIEW_CHARS + 1)) }.validate(),
        )
        assertTrue(
            CanonicalEventViolation.TRACE_ID_COLLIDES_WITH_OTHER_IDENTITY in
                event { copy(taskId = "t", taskRunId = "r", traceId = "r") }.validate(),
        )
    }

    @Test
    fun eventInsideATaskScopeMustAgreeWithThatScope() {
        val expected = AgentExecutionIdentity(
            taskId = "task", taskRunId = "run", stepId = "step", executionId = "exec",
            traceId = "0af7651916cd43dd8448eb211c80319c", messageId = 5L, sessionId = "s",
        )
        val ok = event { copy(taskId = "task", taskRunId = "run", stepId = "step", executionId = "exec", messageId = 5L) }
        assertTrue(ok.validateAgainst(expected).isEmpty())
        val bad = event {
            copy(
                taskId = "other", taskRunId = "run2", stepId = "step2", executionId = "exec2",
                traceId = "ffffffffffffffffffffffffffffffff", messageId = 6L,
            )
        }
        assertEquals(
            setOf(
                CanonicalEventViolation.CONFLICTING_TASK_ID, CanonicalEventViolation.CONFLICTING_TASK_RUN_ID,
                CanonicalEventViolation.CONFLICTING_STEP_ID, CanonicalEventViolation.CONFLICTING_EXECUTION_ID,
                CanonicalEventViolation.CONFLICTING_TRACE_ID, CanonicalEventViolation.CONFLICTING_MESSAGE_ID,
            ),
            bad.validateAgainst(expected).toSet(),
        )
        // An event that omits a field does not contradict the scope.
        assertTrue(event().validateAgainst(expected).isEmpty())
    }

    @Test
    fun everyTraceKindHasAWellFormedTypeThatRoundTripsAndADurability() {
        ExecutionTraceKind.entries.forEach { kind ->
            val type = CanonicalEventType.fromTraceKind(kind)
            assertTrue(type, CanonicalEventType.isWellFormed(type))
            assertEquals(kind, CanonicalEventType.traceKindOrNull(type))
            CanonicalEventType.durability(type) // exhaustive: must not throw
        }
        assertEquals(ExecutionTraceKind.entries.size, ExecutionTraceKind.entries.map(CanonicalEventType::fromTraceKind).toSet().size)
    }

    @Test
    fun governingEventsAreTheOnesTheJournalMustNeverLose() {
        fun d(k: ExecutionTraceKind) = CanonicalEventType.durability(CanonicalEventType.fromTraceKind(k))
        listOf(
            ExecutionTraceKind.EXECUTION_STARTED, ExecutionTraceKind.TOOL_REQUESTED, ExecutionTraceKind.TOOL_STARTED,
            ExecutionTraceKind.TOOL_COMPLETED, ExecutionTraceKind.TOOL_FAILED, ExecutionTraceKind.APPROVAL_REQUESTED,
            ExecutionTraceKind.APPROVAL_APPROVED, ExecutionTraceKind.APPROVAL_REJECTED, ExecutionTraceKind.POLICY_DECISION,
            ExecutionTraceKind.COMPLETED, ExecutionTraceKind.FAILED, ExecutionTraceKind.CANCELLED,
            ExecutionTraceKind.TIMED_OUT, ExecutionTraceKind.RECOVERING,
        ).forEach { assertEquals(it.name, EventDurability.GOVERNING, d(it)) }
        listOf(ExecutionTraceKind.PLANNING, ExecutionTraceKind.REASONING_NOTE, ExecutionTraceKind.TOOL_OUTPUT)
            .forEach { assertEquals(it.name, EventDurability.DISPLAY, d(it)) }
        assertEquals(EventDurability.DISPLAY, CanonicalEventType.durability(CanonicalEventType.MODEL_TURN_RECORDED))
        // Unknown types are kept.
        assertEquals(EventDurability.GOVERNING, CanonicalEventType.durability("future.unknown_type"))
    }

    @Test
    fun legacyTypesAreSanitizedAndNamespaced() {
        assertEquals("execution.legacy_tool", CanonicalEventType.legacy("TOOL"))
        assertEquals("execution.legacy_unknown", CanonicalEventType.legacy("|||"))
        assertTrue(CanonicalEventType.isWellFormed(CanonicalEventType.legacy("Weird Type!")))
    }
}
