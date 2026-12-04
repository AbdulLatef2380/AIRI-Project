package com.airi.assistant.ui.generative

import com.airi.assistant.agent.durable.TaskPlanStep
import com.airi.assistant.agent.durable.TaskStepStatus
import com.airi.assistant.agent.planning.GoalNode
import com.airi.assistant.agent.planning.GraphSnapshot
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceKind
import com.airi.assistant.core.ExecutionTraceStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerativeUiExecutionGraphTest {
    private fun snapshot(vararg nodes: GoalNode): GraphSnapshot = GraphSnapshot(
        goalId = "goal-1", description = "goal", totalNodes = nodes.size,
        doneNodes = 0, failedNodes = 0, skippedNodes = 0, nodes = nodes.toList(),
    )

    private fun event(
        executionId: String = "exec-1", taskId: String? = "task-1", runId: String? = "run-1",
        stepId: String? = "a", sequence: Long = 1, status: ExecutionTraceStatus = ExecutionTraceStatus.RUNNING,
        summary: String = "typed event",
    ) = ExecutionTraceEvent(
        executionId = executionId, sequence = sequence, timestampMs = sequence,
        kind = ExecutionTraceKind.STEP_STARTED, status = status, summary = summary,
        taskId = taskId, runId = runId, stepId = stepId,
    )

    @Test
    fun typedPlanProducesRootsAndDependencyEdges() {
        val result = GenerativeUiExecutionGraphProjector.fromTypedPlan(
            "task-1", "run-1", snapshot(
                GoalNode("a", "A", "action-a"),
                GoalNode("b", "B", "action-b", dependsOn = listOf("a")),
            ),
        ) as GenerativeUiExecutionGraphResult.Accepted
        assertEquals(listOf("a"), result.value.roots.map { it.id })
        assertTrue(result.value.edges.contains(GenerativeUiFlowEdge("a", "b")))
    }

    @Test
    fun missingDependencyAndSelfLoopAreRejected() {
        val missing = GenerativeUiExecutionGraphProjector.fromTypedPlan(
            "task-1", "run-1", snapshot(GoalNode("a", "A", "action", dependsOn = listOf("missing"))),
        )
        val selfLoop = GenerativeUiExecutionGraphProjector.fromTypedPlan(
            "task-1", "run-1", snapshot(GoalNode("a", "A", "action", dependsOn = listOf("a"))),
        )
        assertEquals(GenerativeUiExecutionGraphResult.Reason.MISSING_DEPENDENCY, (missing as GenerativeUiExecutionGraphResult.Rejected).reason)
        assertEquals(GenerativeUiExecutionGraphResult.Reason.MISSING_DEPENDENCY, (selfLoop as GenerativeUiExecutionGraphResult.Rejected).reason)
    }

    @Test
    fun multiNodeCycleAndDuplicateIdsAreRejected() {
        val cycle = GenerativeUiExecutionGraphProjector.fromTypedPlan(
            "task-1", "run-1", snapshot(
                GoalNode("a", "A", "action", dependsOn = listOf("b")),
                GoalNode("b", "B", "action", dependsOn = listOf("a")),
            ),
        )
        val duplicate = GenerativeUiExecutionGraphProjector.fromTaskPlan(
            "task-1", "run-1", listOf(TaskPlanStep("a", "A"), TaskPlanStep("a", "duplicate")),
        )
        assertEquals(GenerativeUiExecutionGraphResult.Reason.CYCLE, (cycle as GenerativeUiExecutionGraphResult.Rejected).reason)
        assertEquals(GenerativeUiExecutionGraphResult.Reason.DUPLICATE_NODE, (duplicate as GenerativeUiExecutionGraphResult.Rejected).reason)
    }

    @Test
    fun traceRequiresMatchingExecutionTaskAndRun() {
        val plan = listOf(GenerativeUiPlanNode("a", "A"))
        assertEquals(GenerativeUiExecutionGraphResult.Reason.IDENTITY_MISMATCH,
            (GenerativeUiExecutionGraphProjector.fromExecutionTrace("task-1", "run-1", "exec-1", plan, listOf(event(taskId = "other"))) as GenerativeUiExecutionGraphResult.Rejected).reason)
        assertEquals(GenerativeUiExecutionGraphResult.Reason.IDENTITY_MISMATCH,
            (GenerativeUiExecutionGraphProjector.fromExecutionTrace("task-1", "run-1", "exec-1", plan, listOf(event(runId = "other"))) as GenerativeUiExecutionGraphResult.Rejected).reason)
        assertEquals(GenerativeUiExecutionGraphResult.Reason.IDENTITY_MISMATCH,
            (GenerativeUiExecutionGraphProjector.fromExecutionTrace("task-1", "run-1", "exec-1", plan, listOf(event(executionId = "other"))) as GenerativeUiExecutionGraphResult.Rejected).reason)
    }

    @Test
    fun traceStatusUsesTypedStatusNotSummaryOrDetail() {
        val plan = listOf(GenerativeUiPlanNode("a", "A"))
        val result = GenerativeUiExecutionGraphProjector.fromExecutionTrace(
            "task-1", "run-1", "exec-1", plan,
            listOf(event(status = ExecutionTraceStatus.COMPLETED, summary = "not completed")),
        ) as GenerativeUiExecutionGraphResult.Accepted
        assertEquals(GenerativeUiTaskNodeStatus.COMPLETED, result.value.nodes.single().status)
    }

    @Test
    fun orphanStepEventIsRejectedAndUnrelatedEventDoesNotCreateNode() {
        val plan = listOf(GenerativeUiPlanNode("a", "A"))
        val orphan = GenerativeUiExecutionGraphProjector.fromExecutionTrace(
            "task-1", "run-1", "exec-1", plan, listOf(event(stepId = "unknown")),
        )
        val unrelated = GenerativeUiExecutionGraphProjector.fromExecutionTrace(
            "task-1", "run-1", "exec-1", plan, listOf(event(stepId = null)),
        ) as GenerativeUiExecutionGraphResult.Accepted
        assertEquals(GenerativeUiExecutionGraphResult.Reason.ORPHAN_EVENT, (orphan as GenerativeUiExecutionGraphResult.Rejected).reason)
        assertEquals(listOf("a"), unrelated.value.nodes.map { it.id })
    }

    @Test
    fun taskPlanStatusIsProjectedFromTypedStatus() {
        val result = GenerativeUiExecutionGraphProjector.fromTaskPlan(
            "task-1", "run-1", listOf(TaskPlanStep("a", "A", status = TaskStepStatus.COMPLETED)),
        ) as GenerativeUiExecutionGraphResult.Accepted
        assertEquals(GenerativeUiTaskNodeStatus.COMPLETED, result.value.nodes.single().status)
    }
}
