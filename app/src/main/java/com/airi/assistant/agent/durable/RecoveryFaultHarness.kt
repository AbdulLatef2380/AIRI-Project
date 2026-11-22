package com.airi.assistant.agent.durable

/** Deterministic fault seams. Implementations are fakes in JVM tests; no connector is invoked here. */
interface RecoveryClock { fun nowMs(): Long }
interface RecoveryProcessGate { fun checkpoint(name: String) }
interface RecoveryTransitionStore { fun commit(task: DurableTask) }
interface RecoveryStorageFault { fun validateCheckpoint(task: DurableTask): Boolean }
interface RecoveryNetworkFault { fun observe(): NetworkObservation }
interface RecoveryProviderFault { fun classify(): ProviderObservation }

data class NetworkObservation(val reachable: Boolean, val partialResponse: Boolean = false, val timedOut: Boolean = false)
data class ProviderObservation(val fault: ProviderFault, val retryAfterMs: Long? = null, val attempt: Int = 0, val maxAttempts: Int = 3)
enum class ProviderFault { NONE, QUOTA, RATE_LIMIT, AUTH, OVERLOAD, NETWORK }
enum class RecoveryFaultPoint { DEADLINE, PROCESS_STOP, STORAGE_CORRUPTION, NETWORK_LOSS, PROVIDER_QUOTA, PROVIDER_RATE_LIMIT, PROVIDER_AUTH, PROVIDER_OVERLOAD, CLOCK_SKEW, DUPLICATE_TRANSITION, CHECKPOINT_BACKUP, RECONCILIATION }

data class RecoveryFixture(
    val name: String,
    val fault: RecoveryFaultPoint,
    val taskId: String,
    val transition: String,
    val resultingStatus: String,
    val safeToReplay: Boolean,
    val diagnostic: String,
    val previousStatus: String = "UNKNOWN",
    val occurredAtMs: Long = 0L,
    val event: String = name
)

/** Domain transition harness. Every emitted fixture is a sanitized transition artifact. */
class RecoveryFaultHarness(
    private val clock: RecoveryClock,
    private val process: RecoveryProcessGate,
    private val storage: RecoveryStorageFault,
    private val network: RecoveryNetworkFault,
    private val provider: RecoveryProviderFault,
    private val onTransition: (RecoveryFixture) -> Unit = {},
    private val transitionStore: RecoveryTransitionStore = object : RecoveryTransitionStore { override fun commit(task: DurableTask) = Unit }
) {
    private val emittedKeys = mutableSetOf<String>()

    fun processStop(task: DurableTask): DurableTask {
        process.checkpoint("before-persisted-transition")
        val result = task.pauseAfterWorkerStop("injected-process-stop", clock.nowMs())
        transitionStore.commit(result)
        emit("process-stop", RecoveryFaultPoint.PROCESS_STOP, task, result, "worker stopped; replay not authorized", false)
        process.checkpoint("after-persisted-transition")
        return result
    }

    fun storageCheck(task: DurableTask): DurableTask {
        if (storage.validateCheckpoint(task)) return task
        val result = task.copy(status = DurableTaskStatus.PAUSED, pauseReason = TaskPauseReason.SYSTEM,
            progressMessage = "Recovery requires checkpoint validation", errorReason = "checkpoint-invalid",
            finishedAtMs = -1L, updatedAtMs = clock.nowMs())
        transitionStore.commit(result)
        emit("storage-corruption", RecoveryFaultPoint.STORAGE_CORRUPTION, task, result,
            "checkpoint/hash invalid; preserve source and verify backup before recovery", false)
        return result
    }

    fun networkCheck(task: DurableTask): DurableTask {
        val observation = network.observe()
        if (observation.reachable && !observation.partialResponse && !observation.timedOut) return task
        val result = if (task.status == DurableTaskStatus.RUNNING) task.copy(
            status = DurableTaskStatus.PAUSED, pauseReason = TaskPauseReason.NETWORK,
            progressMessage = "Paused: network interruption", errorReason = if (observation.timedOut) "network-timeout" else "network-interrupted",
            finishedAtMs = -1L, updatedAtMs = clock.nowMs()) else task
        if (result != task) transitionStore.commit(result)
        emit("network-interruption", RecoveryFaultPoint.NETWORK_LOSS, task, result,
            "network partial/timeout; bounded retries exhausted; side-effect outcome must be reconciled", false)
        return result
    }

    fun providerCheck(task: DurableTask): DurableTask {
        val observation = provider.classify()
        val fault = observation.fault
        if (fault == ProviderFault.NONE || task.status != DurableTaskStatus.RUNNING) return task
        if (fault == ProviderFault.RATE_LIMIT || fault == ProviderFault.OVERLOAD || fault == ProviderFault.NETWORK) {
            val exhausted = observation.attempt >= observation.maxAttempts
            val result = if (!exhausted) task.retry(clock.nowMs()) else task.copy(
                status = DurableTaskStatus.PAUSED, pauseReason = if (fault == ProviderFault.NETWORK) TaskPauseReason.NETWORK else TaskPauseReason.SYSTEM,
                progressMessage = "Waiting for bounded provider retry", errorReason = "temporary-${fault.name.lowercase()}",
                finishedAtMs = -1L, updatedAtMs = clock.nowMs())
            transitionStore.commit(result)
            val faultPoint = when (fault) {
                ProviderFault.RATE_LIMIT -> RecoveryFaultPoint.PROVIDER_RATE_LIMIT
                ProviderFault.NETWORK -> RecoveryFaultPoint.NETWORK_LOSS
                else -> RecoveryFaultPoint.PROVIDER_OVERLOAD
            }
            emit("provider-${fault.name.lowercase()}", faultPoint,
                task, result, "temporary provider response; retry-after=${observation.retryAfterMs ?: -1}; attempt=${observation.attempt}/${observation.maxAttempts}; bounded only", false)
            return result
        }
        val code = if (fault == ProviderFault.QUOTA) "insufficient-quota" else "auth"
        val result = task.pauseForProvider("fake-provider", "fake-model", code, clock.nowMs()) ?: task
        if (result != task) transitionStore.commit(result)
        val point = if (fault == ProviderFault.QUOTA) RecoveryFaultPoint.PROVIDER_QUOTA else RecoveryFaultPoint.PROVIDER_AUTH
        emit("provider-${fault.name.lowercase()}", point, task, result,
            "provider fault categorized: $code; credentials, prompt and raw headers omitted", false)
        return result
    }

    fun deadline(task: DurableTask): DurableTask {
        val result = if (task.status == DurableTaskStatus.RUNNING) task.pauseForBudget(BudgetPauseReason.TASK_DEADLINE_REACHED, clock.nowMs()) ?: task else task
        if (result != task) transitionStore.commit(result)
        emit("deadline", RecoveryFaultPoint.DEADLINE, task, result, "virtual deadline reached; explicit budget continuation required", false)
        return result
    }

    fun settleInterruptedOperation(task: DurableTask, operationId: String): DurableTask {
        val result = task.completeOperation(operationId, DurableOperationStatus.UNKNOWN, safeError = "interrupted-outcome-unknown", nowMs = clock.nowMs()) ?: task
        if (result != task) transitionStore.commit(result)
        emit("operation-unknown", RecoveryFaultPoint.PROCESS_STOP, task, result, "side effect outcome UNKNOWN; reconciliation required before retry", false)
        return result
    }

    fun resumeAfterReconciliation(task: DurableTask, runId: String): DurableTask {
        require(task.operations.none { it.status == DurableOperationStatus.UNKNOWN }) { "Cannot continue while an operation outcome is UNKNOWN" }
        val resumed = task.resume(runId, nowMs = clock.nowMs())
        transitionStore.commit(resumed)
        emit("resume-after-reconciliation", RecoveryFaultPoint.RECONCILIATION, task, resumed,
            "explicit continuation after reconciliation; successful prior steps retained", false)
        return resumed
    }

    /** Detect wall-clock rollback; timestamps are diagnostic only, never replay authorization. */
    fun clockSkew(task: DurableTask, observedNowMs: Long): Boolean {
        val skew = observedNowMs < task.updatedAtMs
        if (skew) emit("clock-skew", RecoveryFaultPoint.CLOCK_SKEW, task, task,
            "clock moved backwards; persisted ordering/version remains authoritative", false, observedNowMs)
        return skew
    }

    /** A second identical transition is recorded as duplicate and has no additional state mutation. */
    fun transitionOnce(key: String, task: DurableTask, next: DurableTask): DurableTask {
        if (key in emittedKeys) {
            emit("duplicate-transition", RecoveryFaultPoint.DUPLICATE_TRANSITION, task, task, "duplicate transition rejected by idempotency key", false)
            return task
        }
        transitionStore.commit(next)
        emittedKeys.add(key)
        emit(key, RecoveryFaultPoint.CHECKPOINT_BACKUP, task, next, "transition committed once; checkpoint backup/hash verification required", false)
        return next
    }

    private fun emit(name: String, point: RecoveryFaultPoint, before: DurableTask, after: DurableTask, note: String, safe: Boolean, time: Long = clock.nowMs()) {
        onTransition(RecoveryFixture(name, point, after.id, "${before.status}->${after.status}", after.status.name, safe,
            note.take(240), before.status.name, time, name))
    }
}
