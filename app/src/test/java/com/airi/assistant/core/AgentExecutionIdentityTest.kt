package com.airi.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentExecutionIdentityTest {
    private val traceId = "0af7651916cd43dd8448eb211c80319c"

    private fun valid() = AgentExecutionIdentity(
        taskId = "task-1",
        taskRunId = "run-1",
        stepId = "step-1",
        executionId = "exec-1",
        traceId = traceId,
        messageId = 7L,
        sessionId = "session-1",
    )

    @Test
    fun wellFormedIdentityHasNoViolationsUnderBothPolicies() {
        assertTrue(valid().validate(IdentityPolicy.STRICT).isEmpty())
        assertTrue(valid().validate(IdentityPolicy.LEGACY_TOLERANT).isEmpty())
    }

    @Test
    fun strictRejectsAliasedTaskRunAndExecutionButLegacyToleratesThem() {
        val aliased = AgentExecutionIdentity(
            taskId = "same", taskRunId = "same", executionId = "same", sessionId = "s",
        )
        val strict = aliased.validate(IdentityPolicy.STRICT)
        assertTrue(IdentityViolation.TASK_RUN_ALIASES_TASK in strict)
        assertTrue(IdentityViolation.EXECUTION_ALIASES_TASK in strict)
        assertTrue(IdentityViolation.EXECUTION_ALIASES_TASK_RUN in strict)
        assertTrue(aliased.validate(IdentityPolicy.LEGACY_TOLERANT).isEmpty())
        assertEquals(
            setOf(
                IdentityGap.ALIASED_TASK_RUN_AND_TASK,
                IdentityGap.ALIASED_EXECUTION_AND_TASK,
                IdentityGap.ALIASED_EXECUTION_AND_TASK_RUN,
            ),
            aliased.aliasGaps(),
        )
    }

    @Test
    fun traceIdMustBeW3cAndNeverCollideWithAnotherRole() {
        assertTrue(
            IdentityViolation.TRACE_ID_NOT_W3C in
                valid().copy(traceId = "trace-exec-1").validate(IdentityPolicy.STRICT),
        )
        assertFalse(
            IdentityViolation.TRACE_ID_NOT_W3C in
                valid().copy(traceId = "trace-exec-1").validate(IdentityPolicy.LEGACY_TOLERANT),
        )
        // Collision is a contradiction even for legacy data.
        val collided = valid().copy(taskRunId = traceId)
        assertTrue(IdentityViolation.TRACE_ID_COLLIDES_WITH_OTHER_IDENTITY in collided.validate(IdentityPolicy.LEGACY_TOLERANT))
        assertFalse(AgentExecutionIdentity.isW3cTraceId("0".repeat(32)))
        assertFalse(AgentExecutionIdentity.isW3cTraceId(traceId.uppercase()))
        assertTrue(AgentExecutionIdentity.isW3cTraceId(traceId))
    }

    @Test
    fun parentLinksCannotPointAtThemselves() {
        val v = valid().copy(
            parentTaskId = "task-1", parentTaskRunId = "run-1", parentExecutionId = "exec-1",
        ).validate(IdentityPolicy.STRICT)
        assertTrue(IdentityViolation.SELF_PARENT_TASK in v)
        assertTrue(IdentityViolation.SELF_PARENT_TASK_RUN in v)
        assertTrue(IdentityViolation.SELF_PARENT_EXECUTION in v)
        assertTrue(
            IdentityViolation.PARENT_RUN_WITHOUT_PARENT_TASK in
                valid().copy(parentTaskRunId = "parent-run").validate(IdentityPolicy.STRICT),
        )
    }

    @Test
    fun blankMalformedAndNonPositiveValuesAreRejected() {
        assertTrue(IdentityViolation.TASK_ID_BLANK in valid().copy(taskId = " ").validate())
        assertTrue(IdentityViolation.SESSION_ID_BLANK in valid().copy(sessionId = "").validate(IdentityPolicy.STRICT))
        assertFalse(IdentityViolation.SESSION_ID_BLANK in valid().copy(sessionId = "").validate(IdentityPolicy.LEGACY_TOLERANT))
        assertTrue(IdentityViolation.MALFORMED_IDENTIFIER in valid().copy(stepId = "has space").validate())
        assertTrue(IdentityViolation.MALFORMED_IDENTIFIER in valid().copy(stepId = "").validate())
        assertTrue(IdentityViolation.MALFORMED_IDENTIFIER in valid().copy(taskRunId = "x".repeat(161)).validate())
        assertTrue(IdentityViolation.NON_POSITIVE_MESSAGE_ID in valid().copy(messageId = 0L).validate())
    }

    @Test
    fun resolverTreatsRunIdWithoutTaskAsOrphanNotAsTaskRun() {
        val r = AgentExecutionIdentityResolver.resolve(
            taskId = null, runId = "run-1", stepId = null, executionId = "e",
            messageId = 1L, sessionId = "s", policy = IdentityPolicy.STRICT,
        )
        assertEquals(
            IdentityResolution.NoTaskScope(setOf(IdentityGap.ORPHAN_RUN_ID_WITHOUT_TASK)),
            r,
        )
    }

    @Test
    fun resolverReportsMissingRunAndSessionInsteadOfInventingThem() {
        val r = AgentExecutionIdentityResolver.resolve(
            taskId = "task", runId = null, stepId = null, executionId = "e",
            messageId = null, sessionId = "", policy = IdentityPolicy.LEGACY_TOLERANT,
        ) as IdentityResolution.Resolved
        assertEquals(null, r.identity.taskRunId)
        assertEquals(setOf(IdentityGap.TASK_RUN_ID_ABSENT, IdentityGap.SESSION_ID_ABSENT), r.gaps)
    }

    @Test
    fun legacyHeaderPrefixIsNotATraceId() {
        // "trace-<executionId>" is the app-local header id, never a W3C trace id.
        assertFalse(AgentExecutionIdentity.isW3cTraceId("trace-exec-1"))
        assertEquals("trace-", LegacyRunIdSemantics.LIVE_HEADER_PREFIX)
    }
}
