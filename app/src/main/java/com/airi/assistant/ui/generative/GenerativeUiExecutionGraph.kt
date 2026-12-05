package com.airi.assistant.ui.generative

import com.airi.assistant.agent.durable.TaskPlanStep
import com.airi.assistant.agent.durable.TaskStepStatus
import com.airi.assistant.agent.planning.GraphSnapshot
import com.airi.assistant.agent.planning.NodeStatus
import com.airi.assistant.core.ExecutionTraceEvent
import com.airi.assistant.core.ExecutionTraceStatus

enum class GenerativeUiExecutionGraphSource { TASK_PLAN, EXECUTION_TRACE }
enum class GenerativeUiTaskNodeStatus { PENDING, RUNNING, WAITING, COMPLETED, FAILED, SKIPPED }

data class GenerativeUiTaskTreeNode(
    val id: String,
    val title: String,
    val status: GenerativeUiTaskNodeStatus,
    val dependsOn: List<String>,
    val source: GenerativeUiExecutionGraphSource,
    val runId: String?,
)

data class GenerativeUiFlowEdge(val from: String, val to: String)
data class GenerativeUiPlanNode(val id: String, val title: String, val dependsOn: List<String> = emptyList(), val status: GenerativeUiTaskNodeStatus = GenerativeUiTaskNodeStatus.PENDING)

data class GenerativeUiExecutionGraph(
    val taskId: String,
    val runId: String?,
    val executionId: String?,
    val source: GenerativeUiExecutionGraphSource,
    val nodes: List<GenerativeUiTaskTreeNode>,
    val edges: List<GenerativeUiFlowEdge>,
) {
    val roots: List<GenerativeUiTaskTreeNode> get() = nodes.filter { it.dependsOn.isEmpty() }
}

sealed interface GenerativeUiExecutionGraphResult {
    data class Accepted(val value: GenerativeUiExecutionGraph) : GenerativeUiExecutionGraphResult
    data class Rejected(val reason: Reason) : GenerativeUiExecutionGraphResult
    enum class Reason { EMPTY_PLAN, DUPLICATE_NODE, MISSING_DEPENDENCY, CYCLE, IDENTITY_MISMATCH, ORPHAN_EVENT }
}

/**
 * The sole source for execution graph claims. Model Timeline/Diagram blocks are
 * deliberately not accepted as a plan or as progress evidence.
 */
object GenerativeUiExecutionGraphProjector {
    fun fromTaskPlan(taskId: String, runId: String?, plan: List<TaskPlanStep>): GenerativeUiExecutionGraphResult {
        if (runId != null && plan.any { it.runId != null && it.runId != runId }) {
            return GenerativeUiExecutionGraphResult.Rejected(GenerativeUiExecutionGraphResult.Reason.IDENTITY_MISMATCH)
        }
        return project(taskId, runId, null, GenerativeUiExecutionGraphSource.TASK_PLAN, plan.map { GenerativeUiPlanNode(it.id, it.title, status = status(it.status)) })
    }

    fun fromTypedPlan(taskId: String, runId: String?, snapshot: GraphSnapshot): GenerativeUiExecutionGraphResult =
        project(taskId, runId, null, GenerativeUiExecutionGraphSource.TASK_PLAN, snapshot.nodes.map {
            GenerativeUiPlanNode(it.id, it.description, it.dependsOn, nodeStatus(it.status))
        })

    fun fromExecutionTrace(
        taskId: String,
        runId: String,
        executionId: String,
        plan: List<GenerativeUiPlanNode>,
        events: List<ExecutionTraceEvent>,
    ): GenerativeUiExecutionGraphResult {
        if (taskId.isBlank() || runId.isBlank() || executionId.isBlank() || plan.isEmpty() || events.isEmpty()) {
            return GenerativeUiExecutionGraphResult.Rejected(GenerativeUiExecutionGraphResult.Reason.IDENTITY_MISMATCH)
        }
        if (events.any { it.executionId != executionId || it.taskId != taskId || it.runId != runId }) {
            return GenerativeUiExecutionGraphResult.Rejected(GenerativeUiExecutionGraphResult.Reason.IDENTITY_MISMATCH)
        }
        val planIds = plan.map { it.id }.toSet()
        if (events.any { it.stepId != null && it.stepId !in planIds }) {
            return GenerativeUiExecutionGraphResult.Rejected(GenerativeUiExecutionGraphResult.Reason.ORPHAN_EVENT)
        }
        val statuses = plan.associate { node ->
            node.id to (latestTraceStatus(events.filter { it.stepId == node.id }) ?: node.status)
        }
        return project(taskId, runId, executionId, GenerativeUiExecutionGraphSource.EXECUTION_TRACE, plan, statuses)
    }

    @JvmName("fromExecutionTraceTaskPlan")
    fun fromExecutionTrace(
        taskId: String,
        runId: String,
        executionId: String,
        plan: List<TaskPlanStep>,
        events: List<ExecutionTraceEvent>,
    ): GenerativeUiExecutionGraphResult {
        if (plan.any { it.runId != null && it.runId != runId }) {
            return GenerativeUiExecutionGraphResult.Rejected(GenerativeUiExecutionGraphResult.Reason.IDENTITY_MISMATCH)
        }
        return fromExecutionTrace(
            taskId, runId, executionId,
            plan.map { GenerativeUiPlanNode(it.id, it.title, status = status(it.status)) }, events,
        )
    }

    private fun project(
        taskId: String,
        runId: String?,
        executionId: String?,
        source: GenerativeUiExecutionGraphSource,
        plan: List<GenerativeUiPlanNode>,
        statuses: Map<String, GenerativeUiTaskNodeStatus> = emptyMap(),
    ): GenerativeUiExecutionGraphResult {
        if (taskId.isBlank() || plan.isEmpty()) return GenerativeUiExecutionGraphResult.Rejected(GenerativeUiExecutionGraphResult.Reason.EMPTY_PLAN)
        val ids = plan.map { it.id }
        if (ids.any(String::isBlank) || ids.size != ids.toSet().size) return GenerativeUiExecutionGraphResult.Rejected(GenerativeUiExecutionGraphResult.Reason.DUPLICATE_NODE)
        val idSet = ids.toSet()
        if (plan.any { it.id in it.dependsOn || it.dependsOn.any { dependency -> dependency !in idSet } }) {
            return GenerativeUiExecutionGraphResult.Rejected(GenerativeUiExecutionGraphResult.Reason.MISSING_DEPENDENCY)
        }
        if (hasCycle(plan)) return GenerativeUiExecutionGraphResult.Rejected(GenerativeUiExecutionGraphResult.Reason.CYCLE)
        val nodes = plan.map { node ->
            GenerativeUiTaskTreeNode(node.id, node.title, statuses[node.id] ?: node.status, node.dependsOn, source, runId)
        }
        return GenerativeUiExecutionGraphResult.Accepted(
            GenerativeUiExecutionGraph(taskId, runId, executionId, source, nodes, plan.flatMap { node -> node.dependsOn.map { GenerativeUiFlowEdge(it, node.id) } }),
        )
    }

    private fun hasCycle(plan: List<GenerativeUiPlanNode>): Boolean {
        val incoming = plan.associate { it.id to it.dependsOn.size }.toMutableMap()
        val outgoing = plan.associate { it.id to mutableListOf<String>() }
        plan.forEach { node -> node.dependsOn.forEach { dependency -> outgoing.getValue(dependency).add(node.id) } }
        val queue = ArrayDeque(incoming.filterValues { it == 0 }.keys)
        var visited = 0
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst(); visited++
            outgoing.getValue(id).forEach { child ->
                val remaining = incoming.getValue(child) - 1
                incoming[child] = remaining
                if (remaining == 0) queue.addLast(child)
            }
        }
        return visited != plan.size
    }

    private fun status(value: TaskStepStatus): GenerativeUiTaskNodeStatus = when (value) {
        TaskStepStatus.PENDING -> GenerativeUiTaskNodeStatus.PENDING
        TaskStepStatus.RUNNING -> GenerativeUiTaskNodeStatus.RUNNING
        TaskStepStatus.PAUSED, TaskStepStatus.WAITING_EXTERNAL, TaskStepStatus.WAITING_TIMER -> GenerativeUiTaskNodeStatus.WAITING
        TaskStepStatus.COMPLETED -> GenerativeUiTaskNodeStatus.COMPLETED
        TaskStepStatus.FAILED -> GenerativeUiTaskNodeStatus.FAILED
        TaskStepStatus.SKIPPED -> GenerativeUiTaskNodeStatus.SKIPPED
    }

    private fun nodeStatus(value: NodeStatus): GenerativeUiTaskNodeStatus = when (value) {
        NodeStatus.PENDING -> GenerativeUiTaskNodeStatus.PENDING
        NodeStatus.RUNNING -> GenerativeUiTaskNodeStatus.RUNNING
        NodeStatus.WAITING_APPROVAL -> GenerativeUiTaskNodeStatus.WAITING
        NodeStatus.ALTERNATIVE_PLANNING -> GenerativeUiTaskNodeStatus.WAITING
        NodeStatus.DENIED -> GenerativeUiTaskNodeStatus.FAILED
        NodeStatus.RECOVERING -> GenerativeUiTaskNodeStatus.RUNNING
        NodeStatus.DONE -> GenerativeUiTaskNodeStatus.COMPLETED
        NodeStatus.FAILED -> GenerativeUiTaskNodeStatus.FAILED
        NodeStatus.SKIPPED -> GenerativeUiTaskNodeStatus.SKIPPED
    }

    private fun latestTraceStatus(events: List<ExecutionTraceEvent>): GenerativeUiTaskNodeStatus? = events
        .maxWithOrNull(compareBy<ExecutionTraceEvent> { it.sequence }.thenBy { it.timestampMs })
        ?.let { event ->
            when (event.status) {
                ExecutionTraceStatus.PENDING -> GenerativeUiTaskNodeStatus.PENDING
                ExecutionTraceStatus.RUNNING, ExecutionTraceStatus.RECOVERING -> GenerativeUiTaskNodeStatus.RUNNING
                ExecutionTraceStatus.WAITING -> GenerativeUiTaskNodeStatus.WAITING
                ExecutionTraceStatus.COMPLETED -> GenerativeUiTaskNodeStatus.COMPLETED
                ExecutionTraceStatus.FAILED, ExecutionTraceStatus.CANCELLED -> GenerativeUiTaskNodeStatus.FAILED
            }
        }
}
