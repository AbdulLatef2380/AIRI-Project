package com.airi.assistant.agent.durable

/**
 * Decides whether a failed durable run is safe to hand back to WorkManager.
 *
 * The opaque generic agent invocation is not replayed after its durable intent
 * exists, even if its model stream reported failure: tools may have succeeded
 * before that failure became visible.
 */
object DurableTaskRetryPolicy {
    fun mayReplayAgent(task: DurableTask): Boolean =
        task.operations.none {
            it.runId == task.currentRunId && it.actionId == "opaque-agent-execution"
        } && task.operations.none {
            it.status == DurableOperationStatus.CLAIMED ||
                it.status == DurableOperationStatus.DISPATCHED ||
                it.status == DurableOperationStatus.UNKNOWN
        } && task.externalOperations.none {
            it.externalStatus == ExternalOperationStatus.UNKNOWN
        }
}
