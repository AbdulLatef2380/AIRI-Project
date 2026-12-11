package com.airi.assistant.agent.durable

/** Creates a bounded context for a fresh run without resubmitting the original task prompt. */
object DurableTaskContinuationInput {
    fun build(task: DurableTask): String {
        val completed = task.plan.filter { it.status == TaskStepStatus.COMPLETED }
            .joinToString("\n") { step ->
                "- ${step.title.take(160)}: ${step.toolSummary.take(400)}"
            }
        val operations = task.externalOperations.filter { it.externalStatus.isTerminal }
            .joinToString("\n") { operation ->
                "- provider=${operation.externalProvider}; status=${operation.externalStatus}; " +
                    "operation=${operation.externalReferenceId.orEmpty()}; result=${operation.resultReference.orEmpty()}"
            }
        val checkpoint = DurableExecutionCheckpointCodec.decode(task.checkpointData)
        return buildString {
            appendLine("Continue the existing durable task in a new execution run.")
            appendLine("Do not repeat completed steps or resubmit any prior side effect.")
            appendLine("Task: ${task.title.take(240)}")
            task.currentStepId?.let { appendLine("Next step: $it") }
            if (completed.isNotBlank()) {
                appendLine("Previously completed steps:")
                appendLine(completed)
            }
            if (operations.isNotBlank()) {
                appendLine("Verified external operation outcomes:")
                appendLine(operations)
            }
            checkpoint?.continuationData?.takeIf { it.isNotBlank() }?.let {
                appendLine("Validated checkpoint data:")
                appendLine(it.take(4_000))
            }
            task.continuationInstruction.takeIf { it.isNotBlank() }?.let {
                appendLine("New continuation instruction:")
                appendLine(it.take(2_000))
            }
        }.trim()
    }

    fun shouldUse(task: DurableTask): Boolean =
        task.runs.size > 1 ||
            task.continuationInstruction.isNotBlank() ||
            task.plan.any { it.status == TaskStepStatus.COMPLETED } ||
            task.externalOperations.any { it.externalStatus.isTerminal }
}
