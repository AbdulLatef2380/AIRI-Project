package com.airi.assistant.agent.coding

import com.airi.assistant.agent.subagent.SubAgentContext
import com.airi.assistant.core.ExecutionStatusBus
import com.airi.assistant.core.RuntimeTraceRedaction
import com.airi.assistant.domain.execution.ExecutionOutcome
import com.airi.assistant.domain.tool.ToolExecutionPipeline
import kotlinx.coroutines.CancellationException

/** Builds a bounded coding task from a user request and its owned execution context. */
fun interface CodingTaskPlanner {
    suspend fun plan(input: String, context: SubAgentContext): CodingTask?
}

/** Production-facing result of a coding execution, including bounded model evidence. */
data class CodingRuntimeResult(
    val report: CodingRepairReport,
    val evidence: String,
)

/**
 * The single production entry point for CodingAgent code execution.
 *
 * Planning is deliberately injected: the model may propose a task, but execution
 * always enters [ToolExecutionPipeline] through [CodingAgentOrchestrator]. No
 * direct filesystem or ProcessBuilder access is available from this class.
 */
class CodingAgentRuntime(
    private val planner: CodingTaskPlanner,
    pipeline: ToolExecutionPipeline,
    private val repairPlanner: CodingRepairPlanner? = null,
    private val maxRepairAttempts: Int = 3,
    private val maxEvidenceChars: Int = 4_000,
) {
    private val pipeline = pipeline

    init {
        require(maxEvidenceChars > 0)
        require(maxRepairAttempts > 0)
    }

    suspend fun execute(input: String, context: SubAgentContext): CodingRuntimeResult {
        val initial = planner.plan(input, context)
            ?: return CodingRuntimeResult(
                report = CodingRepairReport(
                    status = CodingRepairStatus.BLOCKED,
                    attempts = emptyList(),
                    finalTaskId = context.parentTaskId.ifBlank { "coding-unplanned" },
                    finalExecution = CodingAgentExecutionReport(
                        taskId = context.parentTaskId.ifBlank { "coding-unplanned" },
                        status = CodingAgentStatus.BLOCKED,
                        steps = emptyList(),
                        remainingStepIds = emptyList(),
                    ),
                    terminalReason = "planner_returned_no_task",
                ),
                evidence = "coding_status=BLOCKED reason=planner_returned_no_task",
            )
        val orchestrator = CodingAgentOrchestrator(
            TracingCodingToolExecutor(ToolPipelineCodingExecutor(pipeline), context),
        )
        val report = try {
            CodingRepairLoop(
                runner = orchestrator,
                planner = repairPlanner ?: CodingRepairPlanner { request ->
                    planner.plan(
                        input = input,
                        context = context.copy(
                            parentTaskId = request.failedTask.taskId,
                            executionId = request.failedTask.taskId,
                        ),
                    )
                },
                maxAttempts = maxRepairAttempts,
            ).execute(initial)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return CodingRuntimeResult(
                report = CodingRepairReport(
                    status = CodingRepairStatus.FAILED,
                    attempts = emptyList(),
                    finalTaskId = initial.taskId,
                    finalExecution = CodingAgentExecutionReport(
                        taskId = initial.taskId,
                        status = CodingAgentStatus.FAILED,
                        steps = listOf(CodingStepEvidence("runtime", "coding_runtime", "FAILED", "runtime_failure")),
                        remainingStepIds = initial.actions.map { it.stepId },
                    ),
                    terminalReason = "runtime_failure:${error::class.simpleName ?: "unknown"}",
                ),
                evidence = "coding_status=FAILED reason=runtime_failure",
            )
        }
        if (report.finalExecution.status == CodingAgentStatus.CANCELLED) {
            throw CancellationException("Coding task was cancelled")
        }
        return CodingRuntimeResult(report, report.modelContext(maxEvidenceChars))
    }
}

/** Adds execution-owned trace evidence around the real coding pipeline invocation. */
private class TracingCodingToolExecutor(
    private val delegate: CodingToolExecutor,
    private val context: SubAgentContext,
) : CodingToolExecutor {
    override suspend fun execute(request: com.airi.assistant.domain.tool.ToolRequest): ExecutionOutcome {
        val executionId = context.executionId
        val toolName = RuntimeTraceRedaction.token(request.toolId).take(80).ifBlank { "coding_tool" }
        val actionId = "coding:${request.requestId.value.take(80)}"
        val startedAt = System.currentTimeMillis()
        if (executionId.isNotBlank()) {
            ExecutionStatusBus.onToolRequested(executionId, actionId, toolName, "Coding pipeline request", inputParams = request.rawArguments, parentId = context.parentId)
            ExecutionStatusBus.onToolStarted(executionId, actionId, toolName, "Coding pipeline started", inputParams = request.rawArguments, parentId = context.parentId)
        }
        return try {
            val outcome = delegate.execute(request)
            if (executionId.isNotBlank()) {
                val duration = System.currentTimeMillis() - startedAt
                if (outcome is ExecutionOutcome.Success) {
                    ExecutionStatusBus.onToolOutput(executionId, actionId, toolName, outcome.text, parentId = context.parentId)
                }
                when (outcome) {
                    is ExecutionOutcome.Success -> ExecutionStatusBus.onToolCompleted(executionId, actionId, toolName, duration)
                    is ExecutionOutcome.Cancelled -> ExecutionStatusBus.onToolCancelled(executionId, actionId, toolName, duration)
                    is ExecutionOutcome.Timeout -> ExecutionStatusBus.onToolFailed(executionId, actionId, toolName, duration, errorCode = "coding_timeout")
                    is ExecutionOutcome.Failure -> ExecutionStatusBus.onToolFailed(executionId, actionId, toolName, duration, errorCode = "coding_failed")
                    is ExecutionOutcome.Empty -> ExecutionStatusBus.onToolFailed(executionId, actionId, toolName, duration, errorCode = "coding_empty")
                    is ExecutionOutcome.Partial -> ExecutionStatusBus.onToolFailed(executionId, actionId, toolName, duration, errorCode = "coding_partial")
                }
            }
            outcome
        } catch (cancelled: CancellationException) {
            if (executionId.isNotBlank()) {
                ExecutionStatusBus.onToolCancelled(executionId, actionId, toolName, System.currentTimeMillis() - startedAt)
            }
            throw cancelled
        } catch (error: Exception) {
            if (executionId.isNotBlank()) {
                ExecutionStatusBus.onToolFailed(executionId, actionId, toolName, System.currentTimeMillis() - startedAt, errorCode = "coding_execution_failed")
            }
            throw error
        }
    }
}
