package com.airi.assistant.core

import com.airi.assistant.data.run.AgentRunCanonicalAdapter
import com.airi.assistant.data.run.AgentRunEntity
import com.airi.assistant.data.run.AgentRunMapper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CanonicalEventMapperTest {
    @Before @After fun reset() {
        AgentFeatureFlags.resetToDefaults()
        LegacyIdentityGaps.reset()
    }

    private fun trace(
        kind: ExecutionTraceKind = ExecutionTraceKind.TOOL_COMPLETED,
        taskId: String? = "task-1",
        runId: String? = "run-1",
        stepId: String? = "step-1",
        actionId: String? = "action-1",
        executionId: String = "exec-1",
        sessionId: String = "session-1",
    ) = ExecutionTraceEvent(
        executionId = executionId,
        sequence = 3L,
        timestampMs = 1_000L,
        kind = kind,
        summary = "Search finished",
        detail = "detail text",
        outputSummary = "3 results",
        actionId = actionId,
        sessionId = sessionId,
        taskId = taskId,
        runId = runId,
        stepId = stepId,
        messageId = 12L,
        parentId = "exec-1:event:2",
    )

    private fun mapped(m: CanonicalMapping): CanonicalTaskEvent = (m as CanonicalMapping.Mapped).event

    @Test
    fun traceEventMapsEveryIdentityFieldWithoutInventingAny() {
        val e = mapped(CanonicalEventMapper.fromTraceEvent(trace(), recordedAtMs = 5_000L))
        assertEquals("exec-1:event:3", e.eventId)
        assertEquals("execution.tool_completed", e.eventType)
        assertEquals("task-1", e.taskId)
        assertEquals("run-1", e.taskRunId)
        assertEquals("step-1", e.stepId)
        assertEquals("exec-1", e.executionId)
        assertEquals("action-1", e.actionId)
        assertEquals(12L, e.messageId)
        assertEquals("exec-1:event:2", e.parentId)
        assertNull("the legacy header id is not a W3C trace id", e.traceId)
        assertNull("the database assigns sequences", e.sequence)
        assertEquals(3L, e.sourceSequence)
        assertEquals(1_000L, e.occurredAt)
        assertEquals(5_000L, e.recordedAt)
        assertEquals("3 results", e.payloadPreview)
        assertEquals(CanonicalTaskEvent.SOURCE_EXECUTION_TRACE, e.source)
        assertTrue(e.validate().isEmpty())
    }

    @Test
    fun traceEventAndItsAgentEventProjectionMapToTheSameCanonicalEvent() {
        ExecutionTraceKind.entries.forEach { kind ->
            val t = trace(kind = kind, stepId = "step-1", actionId = "action-1")
            val fromTrace = CanonicalEventMapper.fromTraceEvent(t, recordedAtMs = 9L)
            val fromAgent = CanonicalEventMapper.fromAgentEvent(AgentEvent.fromTrace(t), recordedAtMs = 9L)
            assertEquals(kind.name, mapped(fromTrace).copy(source = "x"), mapped(fromAgent).copy(source = "x"))
        }
    }

    @Test
    fun runTableRowKeepsTheCommonFieldsAndRecordsWhatItCannotKnow() {
        val t = trace()
        val agentEvent = AgentEvent.fromTrace(t)
        val row = AgentRunMapper.toEvent(agentEvent)
        val run = AgentRunMapper.liveRun(agentEvent).copy(messageId = 12L)
        val fromRow = mapped(AgentRunCanonicalAdapter.toCanonical(row, run, recordedAtMs = 9L))
        val fromTrace = mapped(CanonicalEventMapper.fromTraceEvent(t, recordedAtMs = 9L))

        assertEquals(fromTrace.eventId, fromRow.eventId)
        assertEquals(fromTrace.eventType, fromRow.eventType)
        assertEquals(fromTrace.actionId, fromRow.actionId)
        assertEquals(fromTrace.parentId, fromRow.parentId)
        assertEquals(fromTrace.occurredAt, fromRow.occurredAt)
        assertEquals(fromTrace.executionId, fromRow.executionId)
        assertEquals(fromTrace.messageId, fromRow.messageId)
        assertEquals(fromTrace.sourceSequence, fromRow.sourceSequence)
        // The run tables never stored task identity, and it is not made up.
        assertNull(fromRow.taskId)
        assertNull(fromRow.taskRunId)
        assertEquals(CanonicalTaskEvent.SOURCE_AGENT_RUN_EVENT, fromRow.source)
        assertEquals(
            1L,
            LegacyIdentityGaps.snapshot()[IdentityGap.LEGACY_RUN_ROW_WITHOUT_TASK_IDENTITY],
        )
    }

    @Test
    fun runTableHeaderIdIsNeverCopiedIntoAnyCanonicalId() {
        val agentEvent = AgentEvent.fromTrace(trace(taskId = null, runId = null))
        val row = AgentRunMapper.toEvent(agentEvent)
        assertEquals("trace-exec-1", row.runId)
        val e = mapped(AgentRunCanonicalAdapter.toCanonical(row, null))
        listOf(e.taskId, e.taskRunId, e.stepId, e.executionId, e.traceId, e.parentId, e.actionId).forEach {
            assertTrue(it?.startsWith("trace-") != true)
        }
        assertNull("without the header row the execution id is unrecoverable", e.executionId)
        assertTrue(IdentityGap.EXECUTION_ID_UNRECOVERABLE in LegacyIdentityGaps.snapshot().keys)
        assertEquals("exec-1", AgentRunCanonicalAdapter.executionIdOfLiveHeader(row.runId))
        assertNull(AgentRunCanonicalAdapter.executionIdOfLiveHeader("f3b1c2d4-uuid"))
        assertNull(AgentRunCanonicalAdapter.executionIdOfLiveHeader("trace-"))
    }

    @Test
    fun runRowTypesMapExactlyOrBecomeExplicitLegacyTypes() {
        assertEquals("execution.tool_started", AgentRunCanonicalAdapter.eventTypeOf("TOOL_STARTED"))
        assertEquals("model.turn_recorded", AgentRunCanonicalAdapter.eventTypeOf("MODEL_TURN"))
        assertEquals("execution.intent_resolved", AgentRunCanonicalAdapter.eventTypeOf("INTENT_RESOLVED"))
        assertEquals("execution.legacy_tool", AgentRunCanonicalAdapter.eventTypeOf("TOOL|TOOL_STARTED|TOOL_COMPLETED"))
        assertEquals("execution.legacy_verify", AgentRunCanonicalAdapter.eventTypeOf("VERIFY"))
    }

    @Test
    fun eventWithoutTaskIsADiagnosticEventNotAnError() {
        val m = CanonicalEventMapper.fromTraceEvent(trace(taskId = null, runId = null))
        val e = mapped(m)
        assertNull(e.taskId)
        assertNull(e.taskRunId)
        assertEquals("step-1", e.stepId)
        assertEquals(emptyMap<IdentityGap, Long>(), LegacyIdentityGaps.snapshot())
    }

    @Test
    fun orphanRunIdIsDroppedAndCountedNeverPromotedToATaskRun() {
        val e = mapped(CanonicalEventMapper.fromTraceEvent(trace(taskId = null, runId = "run-9")))
        assertNull(e.taskRunId)
        assertEquals(1L, LegacyIdentityGaps.snapshot()[IdentityGap.ORPHAN_RUN_ID_WITHOUT_TASK])
    }

    @Test
    fun liveEventsWithAliasedIdsAreRejectedWhenTheIdentityFlagIsOn() {
        // ProductionAgentOrchestrator writes taskId == runId == executionId.
        val aliased = trace(taskId = "x", runId = "x", executionId = "x")
        val rejected = CanonicalEventMapper.fromTraceEvent(aliased) as CanonicalMapping.Rejected
        assertTrue(IdentityViolation.TASK_RUN_ALIASES_TASK in rejected.identityViolations)
        // Flag off: lenient, alias is reported as a gap instead.
        AgentFeatureFlags.setEnabled(AgentFeatureFlag.CANONICAL_EXECUTION_IDENTITY, false)
        val lenient = mapped(CanonicalEventMapper.fromTraceEvent(aliased))
        assertEquals("x", lenient.taskId)
        assertTrue(IdentityGap.ALIASED_TASK_RUN_AND_TASK in LegacyIdentityGaps.snapshot().keys)
    }

    @Test
    fun legacyRecordsAreAlwaysReadTolerantlyEvenWithTheFlagOn() {
        val aliased = trace(taskId = "x", runId = "x", executionId = "x", sessionId = "")
        val e = mapped(CanonicalEventMapper.fromTraceEvent(aliased, origin = MappingOrigin.LEGACY_RECORD))
        assertEquals("x", e.taskRunId)
    }

    @Test
    fun legacyRecordMissingScopeFieldsStillMapsButALiveOneIsRejected() {
        val noAction = trace(kind = ExecutionTraceKind.TOOL_STARTED, actionId = null)
        // ExecutionTraceBuffer would never produce this; a hand-built/legacy record can.
        val live = CanonicalEventMapper.fromTraceEvent(noAction) as CanonicalMapping.Rejected
        assertTrue(CanonicalEventViolation.ACTION_ID_REQUIRED in live.eventViolations)
        assertTrue(CanonicalEventMapper.fromTraceEvent(noAction, origin = MappingOrigin.LEGACY_RECORD) is CanonicalMapping.Mapped)
    }

    @Test
    fun agentEventsWithoutAnExactKindUseTheCompatibilityContract() {
        fun ev(type: AgentEvent.Type, kind: ExecutionTraceKind? = null) = AgentEvent(
            eventId = "exec-1:x", executionId = "exec-1", sessionId = "s", sequence = 0L,
            timestampMs = 1L, type = type, title = "t", traceKind = kind,
        )
        assertEquals("model.turn_recorded", CanonicalEventMapper.eventTypeOf(ev(AgentEvent.Type.MODEL_TURN)))
        assertEquals("execution.intent_resolved", CanonicalEventMapper.eventTypeOf(ev(AgentEvent.Type.INTENT_RESOLVED)))
        assertEquals("execution.tools_exposed", CanonicalEventMapper.eventTypeOf(ev(AgentEvent.Type.TOOLS_EXPOSED)))
        assertEquals("execution.skill_loaded", CanonicalEventMapper.eventTypeOf(ev(AgentEvent.Type.SKILL_LOADED)))
        assertEquals(
            "execution.tool_failed",
            CanonicalEventMapper.eventTypeOf(ev(AgentEvent.Type.TOOL_RESULT, ExecutionTraceKind.TOOL_FAILED)),
        )
        AgentEvent.Type.entries.forEach {
            assertTrue(CanonicalEventType.isWellFormed(CanonicalEventMapper.eventTypeOf(ev(it))))
        }
        val m = CanonicalEventMapper.fromAgentEvent(ev(AgentEvent.Type.INTENT_RESOLVED))
        assertEquals("exec-1:x", mapped(m).eventId)
    }

    @Test
    fun previewIsBoundedAndEventIdIsStableAcrossResends() {
        val long = trace().copy(outputSummary = "y".repeat(5_000))
        val a = mapped(CanonicalEventMapper.fromTraceEvent(long, recordedAtMs = 1L))
        val b = mapped(CanonicalEventMapper.fromTraceEvent(long, recordedAtMs = 2L))
        assertEquals(CanonicalTaskEvent.MAX_PAYLOAD_PREVIEW_CHARS, a.payloadPreview!!.length)
        assertEquals(a.eventId, b.eventId)
    }

    @Test
    fun sampleRunEntityCompilesAgainstTheRealSchema() {
        // Guards the adapter against AgentRunEntity gaining/losing the columns it reads.
        val run = AgentRunEntity(id = "trace-e", title = "t", status = "RUNNING", startedAtMs = 1L, executionId = "e", messageId = 3L)
        assertEquals("e", run.executionId)
    }
}
