package com.airi.assistant.ui.activity

import com.airi.assistant.ui.trace.UnifiedExecutionTraceEvent
import com.airi.assistant.ui.trace.UnifiedExecutionTraceProjection
import com.airi.assistant.ui.trace.UnifiedExecutionTraceSummary
import com.airi.assistant.ui.trace.UnifiedTraceCategory
import org.junit.Assert.assertEquals
import org.junit.Test

class ActivityStepsTest {
    private fun event(
        id: String, category: UnifiedTraceCategory, status: TaskStatus,
        tag: String? = null, errorCode: String? = null,
    ) = UnifiedExecutionTraceEvent(
        executionId = "run", eventId = id, actionId = id, sequence = 1, timestampMs = 1,
        title = id, status = status, detailLog = null, category = category,
        machineTag = tag, errorCode = errorCode,
    )

    private fun timeline(isWorking: Boolean, vararg events: UnifiedExecutionTraceEvent) = buildActivityTimeline(
        UnifiedExecutionTraceProjection(events.toList(), emptyList(), UnifiedExecutionTraceSummary()), isWorking,
    )

    /** The screenshot case: a failed search, internal phases left "running", then completion. */
    @Test
    fun finishedRunHasNoSpinnersAndNoInternalRows() {
        val result = timeline(
            false,
            event("step", UnifiedTraceCategory.TASK, TaskStatus.COMPLETED, "agent_step"),
            event("web_search", UnifiedTraceCategory.SEARCH, TaskStatus.FAILED, "tool_call", "tool_timeout"),
            event("verify", UnifiedTraceCategory.SYSTEM, TaskStatus.RUNNING, "verification_started"),
            event("next", UnifiedTraceCategory.SYSTEM, TaskStatus.RUNNING, "next_model_request"),
            event("end", UnifiedTraceCategory.SYSTEM, TaskStatus.COMPLETED, "execution_completed"),
        )
        assertEquals(listOf("web_search"), result.steps.map { it.id })
        assertEquals(RunOutcome.DONE_WITH_ISSUES, result.outcome)
        assertEquals(StepProblem.TIMEOUT, result.problem)
    }

    @Test
    fun unresolvedStepIsInterruptedNotSuccessful() {
        val result = timeline(false, event("tool", UnifiedTraceCategory.TOOL, TaskStatus.RUNNING))
        assertEquals(StepState.INTERRUPTED, result.steps.single().state)
    }

    @Test
    fun liveRunKeepsRunningStep() {
        val result = timeline(true, event("tool", UnifiedTraceCategory.TOOL, TaskStatus.RUNNING))
        assertEquals(RunOutcome.WORKING, result.outcome)
        assertEquals("tool", result.current?.id)
    }

    @Test
    fun rejectedVerificationFailsItsStep() {
        val result = timeline(
            false,
            event("a", UnifiedTraceCategory.TOOL, TaskStatus.COMPLETED, "tool_call"),
            event("v", UnifiedTraceCategory.SYSTEM, TaskStatus.FAILED, "verification_failed").copy(actionId = "a"),
        )
        assertEquals(StepProblem.VERIFICATION, result.steps.single().problem)
        assertEquals(RunOutcome.FAILED, result.outcome)
    }

    @org.junit.Test
    fun stepsAreGroupedAtEachIntroduction() {
        fun step(id: String) = ActivityStep(id, StepKind.COMMAND, StepState.DONE, id, null, null)
        val groups = groupSteps(listOf(step("a"), step("b"), step("c")), setOf("c"))
        org.junit.Assert.assertEquals(listOf(listOf("a", "b"), listOf("c")), groups.map { g -> g.steps.map { it.id } })
        org.junit.Assert.assertTrue(groupSteps(emptyList(), emptySet()).isEmpty())
    }

    @org.junit.Test
    fun groupHeaderCountsEachKindInOrder() {
        fun of(id: String, kind: StepKind) = ActivityStep(id, kind, StepState.DONE, id, null, null)
        val counts = groupCounts(
            listOf(of("a", StepKind.FILE_WRITE), of("b", StepKind.COMMAND), of("c", StepKind.COMMAND),
                of("d", StepKind.MEMORY), of("e", StepKind.CONNECTOR)),
        )
        org.junit.Assert.assertEquals(
            listOf(GroupKind.WRITE to 1, GroupKind.COMMAND to 2, GroupKind.TOOL to 2), counts,
        )
    }
}
