package com.airi.assistant.agent.durable

/** Platform-neutral projection used to build WorkManager constraints. */
data class DurableTaskWorkConstraints(
    val requiresNetwork: Boolean,
    val requiresCharging: Boolean,
)

object DurableTaskWorkPolicy {
    fun constraints(task: DurableTask) = DurableTaskWorkConstraints(
        requiresNetwork = task.requiresNetwork,
        requiresCharging = task.requiresCharging,
    )
}
