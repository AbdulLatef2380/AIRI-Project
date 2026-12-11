package com.airi.assistant.agent.durable

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import com.airi.assistant.R
import com.airi.assistant.domain.background.BackgroundWorkNames
import com.airi.assistant.memory.AiriDatabase

/**
 * Manager for durable long-running tasks that survive app closure.
 *
 * ─────────────────────────────────────────────────────────────────────────
 * PERSISTENCE MODEL
 * ─────────────────────────────────────────────────────────────────────────
 *
 *   Tasks are persisted in the task tables of AiriDatabase (Room). The former
 *   {filesDir}/durable_tasks.json is imported once through a verified transaction
 *   and retained unchanged as a recovery source; it is no longer a write target.
 *
 *   The transactional outbox records schedule intent with the task row. WorkManager
 *   dispatch is outside the SQLite transaction and uses unique KEEP work names.
 *
 * ─────────────────────────────────────────────────────────────────────────
 * EXECUTION MODEL
 * ─────────────────────────────────────────────────────────────────────────
 *
 *   Each task is submitted to WorkManager as a OneTimeWorkRequest with a
 *   unique work name (the task ID). WorkManager handles:
 *     - Retry on failure (backoff policy)
 *     - Constraint satisfaction (network, charging)
 *     - Persistence across process kills
 *
 *   The DurableTaskWorker reads the task from Room, executes it, and commits
 *   state changes back to the same database.
 *
 * ─────────────────────────────────────────────────────────────────────────
 * CHECKPOINT SEMANTICS
 * ─────────────────────────────────────────────────────────────────────────
 *
 *   Sub-agents may call [updateCheckpoint] to write intermediate state. A
 *   checkpoint is evidence/context, not permission to replay an ambiguous side
 *   effect. The generic worker claims new work only from QUEUED; safe continuation
 *   and external-operation scheduling require explicit policies and transitions.
 */
class DurableTaskManager(private val context: Context) : AutoCloseable, com.airi.assistant.agent.loop.AgentLoopTaskStore {

    private val TAG = "DurableTaskManager"
    private val gson = Gson()
    private val taskJsonCodec = DurableTaskJsonCodec(gson)
    private val taskStore = DurableTaskRoomStore(AiriDatabase.getDatabase(context), taskJsonCodec)
    private val externalOperationWorkScheduler = ExternalOperationWorkScheduler(context)
    // ── In-memory cache (source of truth for UI) ──────────────────────────────

    private val taskCache = ConcurrentHashMap<String, DurableTask>()
    /** OS-managed leases enforce project exclusion and the run cap across process instances. */
    private val activeExecutionLeases = ConcurrentHashMap<String, DurableTaskExecutionLease>()
    private val executionLeaseDirectory = java.io.File(context.filesDir, "durable-project-locks")
    private val executionRollout = TaskExecutionRollout(
        SharedPreferencesTaskExecutionConfigMetricsStore(
            context.getSharedPreferences("task_execution_rollout", Context.MODE_PRIVATE)
        )
    )
    private val _tasks = MutableStateFlow<List<DurableTask>>(emptyList())
    private var externalPollerChangeListener: AutoCloseable? = null
    private var persistenceBlockedReason: String? = null
    @Volatile private var initializationComplete = false
    val tasks: StateFlow<List<DurableTask>> = _tasks.asStateFlow()
    /** False only when durable storage failed verification; chat can still run without a task owner. */
    val persistenceAvailable: Boolean
        @Synchronized get() = initializationComplete && persistenceBlockedReason == null

    init {
        createNotificationChannel()
        externalPollerChangeListener = ExternalOperationPollerRegistry.addChangeListener {
            if (!initializationComplete) return@addChangeListener
            runCatching { reconcileExternalOperationWork() }
                .onFailure { error -> Log.e(TAG, "External operation work reconciliation failed", error) }
        }
        // A manager must not expose a partially restored cache. Reads immediately
        // following construction are used by foreground execution and approval
        // recovery, so loading and startup reconciliation form one synchronous
        // readiness barrier. This is deliberately not a delay: it completes only
        // after Room state is loaded and recovery's durable transitions are done.
        loadFromDisk()
        if (initializationComplete) {
            runCatching {
                drainTaskOutbox()
                reconcileAfterProcessRestart() to reconcileExternalOperationWork()
            }
                .onSuccess { (recovery, external) ->
                    Log.i(
                        TAG,
                        "Startup recovery paused=${recovery.pausedInterruptedTaskIds.size} " +
                            "queued=${recovery.scheduledQueuedTaskIds.size}/${recovery.eligibleQueuedTaskIds.size} " +
                            "external_waits=${recovery.waitingExternalTaskIds.size} " +
                            "external_polls=${external.scheduled} missing_adapter=${external.missingAdapter} " +
                            "reconciliation=${external.needsReconciliation} enqueue_failures=${external.scheduleFailures}"
                    )
                }
                .onFailure { error ->
                    Log.e(TAG, "Startup task recovery failed; no interrupted task was replayed", error)
                }
        }
    }

    @Synchronized
    override fun close() {
        externalPollerChangeListener?.close()
        externalPollerChangeListener = null
        activeExecutionLeases.keys.toList().forEach { taskId ->
            runCatching {
                updateTask(taskId) {
                    if (status == DurableTaskStatus.RUNNING) pauseAfterWorkerStop("task-manager-closed") else this
                }
            }.onFailure { error -> Log.e(TAG, "Could not durably pause task before releasing its lease", error) }
        }
        activeExecutionLeases.values.forEach { runCatching { it.close() } }
        activeExecutionLeases.clear()
    }

    /**
     * Reconcile persisted work once per process startup. Interrupted RUNNING
     * tasks are durably paused before any queue is scheduled; only QUEUED tasks
     * are eligible for the generic worker, using its unique KEEP work name.
     */
    @Synchronized
    private fun reconcileAfterProcessRestart(
        nowMs: Long = System.currentTimeMillis()
    ): DurableTaskRecoverySummary = DurableTaskRecoveryRunner(
        persistInterrupted = { putTask(it) },
        scheduleQueued = { task ->
            if (!scheduleQueuedTask(task.id)) {
                error("Queued task ${task.id} could not be scheduled")
            }
        },
    ).reconcile(taskCache.values.toList(), nowMs)

    // ─────────────────────────────────────────────────────────────────────────
    // Public API
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Queue a new durable task for execution.
     * Returns the task ID (UUID) for tracking.
     */
    @Synchronized
    fun enqueue(task: DurableTask): String {
        require(task.status == DurableTaskStatus.QUEUED && !task.isTerminal) {
            "Only a new QUEUED task may be enqueued; use an explicit continuation for existing work"
        }
        require(!taskCache.containsKey(task.id)) {
            "Task ${task.id} already exists; enqueue cannot overwrite or revive it"
        }
        val queued = task.copy(updatedAtMs = System.currentTimeMillis())
        if (!putTask(queued, scheduleOutbox = true)) return ""
        drainTaskOutbox()
        Log.i(TAG, "AIRI DURABLE_TASK_ENQUEUED id=${task.id} title='${task.title}'")
        return task.id
    }

    /**
     * Registers a task executed by the foreground orchestrator. Unlike [enqueue],
     * this never creates a second WorkManager execution for the same user intent.
     */
    override fun registerInProcess(task: DurableTask): String {
        if (taskCache.containsKey(task.id)) return task.id
        val now = System.currentTimeMillis()
        if (!putTask(
            task.copy(updatedAtMs = now).appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.TASK_REGISTERED,
                    summary = "Task registered for foreground execution",
                    recordedAtMs = now
                )
            )
        )) return ""
        Log.i(TAG, "AIRI DURABLE_TASK_REGISTERED_IN_PROCESS id=${task.id}")
        return task.id
    }

    /**
     * Reconciles one already-persisted QUEUED task with WorkManager.
     *
     * This is intentionally separate from [registerInProcess]: foreground chat
     * execution must not create a second worker for the same intent. Recovery
     * callers may use this seam to retry a failed outbox dispatch; only QUEUED
     * tasks are accepted and unique KEEP semantics remain authoritative.
     */
    @Synchronized
    fun scheduleQueuedTask(taskId: String): Boolean {
        val task = taskCache[taskId] ?: return false
        if (task.status != DurableTaskStatus.QUEUED || task.isTerminal) return false
        return runCatching { submitToWorkManager(task) }
            .onFailure { error ->
                Log.e(TAG, "Failed to schedule queued task id=$taskId", error)
            }
            .isSuccess
    }

    /** Starts one new durable run only from QUEUED; waiting/running runs are never replayed. */
    @Synchronized
    override fun beginRun(taskId: String, runId: String, stepId: String?): Boolean {
        val existing = taskCache[taskId] ?: return false
        if (existing.status != DurableTaskStatus.QUEUED || existing.runs.any { it.id == runId }) return false
        if (!executionRollout.mayStartNewExecution()) {
            markQueuedWait(existing, TaskQueueWaitReason.FEATURE_ROLLOUT_DISABLED)
            return false
        }
        val firstQueued = DurableTaskSchedulingPolicy.order(taskCache.values.filter {
            it.status == DurableTaskStatus.QUEUED
        }).firstOrNull()
        if (firstQueued != null && firstQueued.id != taskId) {
            markQueuedWait(existing, TaskQueueWaitReason.HIGHER_PRIORITY_TASK)
            return false
        }
        if (!DurableTaskSchedulingPolicy.mayStart(
                taskCache.values.count { it.status == DurableTaskStatus.RUNNING },
                DurableTaskSchedulingPolicy.CONCURRENCY_LIMIT
            )) {
            markQueuedWait(existing, TaskQueueWaitReason.CONCURRENCY_LIMIT)
            return false
        }
        if (!acquireExecutionLease(existing, runId, acquireProjectWriteLock = true)) return false
        try {
            updateTask(taskId) {
                beginRun(runId = runId, stepId = stepId).copy(queueWaitReason = null).appendTimeline(
                    TaskTimelineEvent(
                        type = TaskTimelineEventType.RUN_STARTED,
                        summary = "Execution run started",
                        runId = runId,
                        stepId = stepId
                    )
                )
            }
        } catch (error: Throwable) {
            releaseExecutionLease(taskId)
            throw error
        }
        return taskCache[taskId]?.let { it.status == DurableTaskStatus.RUNNING && it.currentRunId == runId } == true
    }

    /** Change the durable queue priority without changing task identity or state. */
    @Synchronized
    fun updatePriority(taskId: String, priority: Int): Boolean {
        val task = taskCache[taskId] ?: return false
        if (task.status != DurableTaskStatus.QUEUED) return false
        putTask(task.copy(priority = priority.coerceIn(-100, 100)))
        return true
    }

    fun taskExecutionFlags(): TaskExecutionFlags = executionRollout.flags()
    fun mayStartNewExecution(): Boolean = executionRollout.mayStartNewExecution()
    fun recordExecutionRolloutSignal(signal: RolloutSignal, elapsedMs: Long) = executionRollout.record(signal, elapsedMs)
    fun taskExecutionKillSwitchActive(): Boolean = executionRollout.isKillSwitchActive()
    fun setTaskExecutionFlags(flags: TaskExecutionFlags) = executionRollout.setFlags(flags)
    fun setTaskExecutionKillSwitch(active: Boolean) {
        if (active) executionRollout.rollbackToDisabled() else executionRollout.setKillSwitch(false)
    }
    fun configureTaskExecutionRollout(stage: RolloutStage, percent: Int, health: RolloutHealth?): Boolean =
        executionRollout.configureStage(stage, percent, health)

    private fun markQueuedWait(task: DurableTask, reason: TaskQueueWaitReason) {
        if (task.status == DurableTaskStatus.QUEUED && task.queueWaitReason != reason) {
            putTask(task.copy(queueWaitReason = reason, progressMessage = when (reason) {
                TaskQueueWaitReason.CONCURRENCY_LIMIT -> "Waiting for an execution slot"
                TaskQueueWaitReason.PROJECT_RESOURCE_LOCK -> "Waiting for the project resource lock"
                TaskQueueWaitReason.FEATURE_ROLLOUT_DISABLED -> "Waiting for task execution rollout to be enabled"
                TaskQueueWaitReason.HIGHER_PRIORITY_TASK -> "Waiting for an earlier higher-priority task"
            }))
        }
    }

    private fun acquireExecutionLease(task: DurableTask, runId: String, acquireProjectWriteLock: Boolean): Boolean {
        if (activeExecutionLeases.containsKey(task.id)) return true
        return when (val attempt = DurableTaskExecutionLease.tryAcquire(
            directory = executionLeaseDirectory,
            task = task,
            runId = runId,
            maxConcurrentRuns = DurableTaskSchedulingPolicy.CONCURRENCY_LIMIT,
            acquireProjectWriteLock = acquireProjectWriteLock,
        )) {
            is DurableTaskExecutionLease.Attempt.Waiting -> {
                markQueuedWait(task, attempt.reason)
                false
            }
            is DurableTaskExecutionLease.Attempt.Acquired -> {
                val previous = activeExecutionLeases.putIfAbsent(task.id, attempt.lease)
                if (previous != null) attempt.lease.close()
                true
            }
        }
    }

    private fun releaseExecutionLease(taskId: String) {
        activeExecutionLeases.remove(taskId)?.let { lease -> runCatching { lease.close() } }
    }

    /**
     * Explicitly continue a paused task on a fresh run. A stale UI command is
     * rejected when expectedStateVersion does not match the durable aggregate.
     */
    @Synchronized
    fun resumeTask(
        taskId: String,
        expectedStateVersion: Long,
        userInstruction: String = "",
        providerId: String? = null,
        modelId: String? = null,
        providerConfigurationChanged: Boolean = false,
        runId: String = UUID.randomUUID().toString(),
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val existing = taskCache[taskId] ?: return false
        if (existing.stateVersion != expectedStateVersion) return false
        if (!executionRollout.mayStartNewExecution()) return false
        val resumed = runCatching {
            existing.resume(
                runId = runId,
                userInstruction = userInstruction,
                providerId = providerId,
                modelId = modelId,
                providerConfigurationChanged = providerConfigurationChanged,
                nowMs = nowMs,
            )
                .appendTimeline(
                    TaskTimelineEvent(
                        type = TaskTimelineEventType.RECOVERY_ATTEMPTED,
                        summary = "Task explicitly resumed from a durable checkpoint",
                        runId = runId,
                        stepId = existing.currentStepId,
                        recordedAtMs = nowMs
                    )
                )
        }.getOrNull() ?: return false
        if (!acquireExecutionLease(existing, runId, acquireProjectWriteLock = true)) return false
        try {
            putTask(resumed.copy(queueWaitReason = null))
        } catch (error: Throwable) {
            releaseExecutionLease(taskId)
            throw error
        }
        return taskCache[taskId]?.let { it.status == DurableTaskStatus.RUNNING && it.currentRunId == runId } == true
    }

    /**
     * Apply an explicit New Mission or Continue Existing Task command.
     *
     * The command gate reads the same synchronized cache that is used by the
     * write handlers. Continuation then performs a second state-version check
     * in [resumeTask], so a command that races another update cannot revive a
     * stale task or accidentally create a second run.
     */
    @Synchronized
    fun executeContinuityCommand(
        command: TaskContinuityCommand,
        runId: String = UUID.randomUUID().toString(),
    ): TaskContinuityCommandExecutor.Result = TaskContinuityCommandExecutor.execute(
        command = command,
        tasks = taskCache.toMap(),
        createNewMission = { task ->
            runCatching { enqueue(task).isNotBlank() }.getOrDefault(false)
        },
        resumeExistingTask = { taskId, expectedStateVersion, userInstruction ->
            if (resumeTask(
                    taskId = taskId,
                    expectedStateVersion = expectedStateVersion,
                    userInstruction = userInstruction,
                    runId = runId,
                )) runId else null
        },
    )

    /** Applies a task tracking control only against the exact rendered aggregate version. */
    @Synchronized
    fun executeTaskControlCommand(
        command: TaskControlCommand,
        runId: String = UUID.randomUUID().toString(),
    ): TaskControlCommandResult {
        val task = taskCache[command.taskId]
        when (val decision = TaskControlCommandGate.decide(command, task)) {
            is TaskControlDecision.Rejected -> return TaskControlCommandResult.Rejected(decision.reason)
            TaskControlDecision.Accepted -> Unit
        }
        val applied = when (command) {
            is TaskControlCommand.Pause -> pauseForUser(
                taskId = command.taskId,
                reason = "task-tracking-pause",
            )
            is TaskControlCommand.Resume -> resumeTask(
                taskId = command.taskId,
                expectedStateVersion = command.expectedStateVersion,
                runId = runId,
            )
            is TaskControlCommand.Cancel -> cancelTask(
                taskId = command.taskId,
                expectedStateVersion = command.expectedStateVersion,
            )
        }
        return if (applied) TaskControlCommandResult.Applied else TaskControlCommandResult.PersistenceFailed
    }

    /** Persist a GenUI source-action claim in the durable task aggregate. */
    @Synchronized
    fun stageGenerativeUiAction(action: DurableUiActionState): Boolean {
        val task = taskCache[action.sourceTaskId] ?: return false
        val updated = DurableUiActionStateGate.stage(task, action) ?: return false
        return runCatching { putTask(updated) }.isSuccess
    }

    /** Move one exact source action forward; only STAGED -> CLAIMED -> terminal is legal. */
    @Synchronized
    fun transitionGenerativeUiAction(action: DurableUiActionState): Boolean {
        val task = taskCache[action.sourceTaskId] ?: return false
        val updated = DurableUiActionStateGate.transition(task, action) ?: return false
        return runCatching { putTask(updated) }.isSuccess
    }

    /** Persist a typed budget pause without converting it into a terminal failure. */
    @Synchronized
    fun pauseForBudget(
        taskId: String,
        reason: BudgetPauseReason,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val existing = taskCache[taskId] ?: return false
        val paused = existing.pauseForBudget(reason, nowMs) ?: return false
        putTask(paused)
        return taskCache[taskId]?.let {
            it.status == DurableTaskStatus.PAUSED_BUDGET && it.budgetPauseReason == reason
        } == true
    }

    /** Explicit chat Stop: pause only the requested task and retain its checkpoint. */
    @Synchronized
    fun pauseForUser(
        taskId: String,
        reason: String = "user-stop",
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val existing = taskCache[taskId] ?: return false
        val paused = existing.pauseForUser(reason, nowMs) ?: return false
        putTask(paused)
        return taskCache[taskId]?.let {
            it.status == DurableTaskStatus.PAUSED && it.pauseReason == TaskPauseReason.USER
        } == true
    }

    /** Persist a provider configuration pause without converting the task to FAILED. */
    @Synchronized
    fun pauseForProvider(
        taskId: String,
        providerId: String,
        modelId: String,
        safeCode: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val existing = taskCache[taskId] ?: return false
        val paused = existing.pauseForProvider(providerId, modelId, safeCode, nowMs) ?: return false
        putTask(paused)
        return taskCache[taskId]?.let {
            it.status == DurableTaskStatus.PAUSED_PROVIDER &&
                it.pauseReason == TaskPauseReason.PROVIDER && it.providerPauseCode == safeCode.take(60)
        } == true
    }

    /** Persist an external operation and yield its exact active run/step; true means the intent is durable. */
    @Synchronized
    fun beginExternalOperation(
        taskId: String,
        operation: ExternalOperation,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val existing = taskCache[taskId] ?: return false
        val waiting = existing.waitForExternalOperation(operation, nowMs) ?: return false
        if (!putTask(waiting)) return false
        reconcileExternalOperationWork(nowMs)
        // True means the external intent is durably recorded, even if recovery
        // immediately pauses it for manual reconciliation. Callers must not resubmit.
        return true
    }

    @Synchronized
    fun requestExternalOperationCancellation(
        taskId: String,
        operationId: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val existing = taskCache[taskId] ?: return false
        val requested = existing.requestExternalCancellation(operationId, nowMs) ?: return false
        if (!putTask(requested)) return false
        return taskCache[taskId]?.externalOperations?.any {
            it.operationId == operationId && it.cancellationState == ExternalOperationCancellationState.REQUESTED
        } == true
    }

    /** Commit a side-effect intent before invoking a connector. */
    @Synchronized
    fun prepareOperation(taskId: String, operation: DurableOperation, nowMs: Long = System.currentTimeMillis()): Boolean {
        val existing = taskCache[taskId] ?: return false
        val prepared = existing.prepareOperation(operation, nowMs) ?: return false
        putTask(prepared)
        return taskCache[taskId]?.operations?.any {
            it.operationId == operation.operationId && it.status == DurableOperationStatus.PREPARED
        } == true
    }

    /** Claim a prepared operation; repeated claims are rejected rather than replayed. */
    @Synchronized
    fun claimOperation(taskId: String, operationId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val existing = taskCache[taskId] ?: return false
        val claimed = existing.claimOperation(operationId, nowMs) ?: return false
        putTask(claimed)
        return taskCache[taskId]?.operations?.any {
            it.operationId == operationId && it.status == DurableOperationStatus.CLAIMED
        } == true
    }

    /** Record that a claimed intent was handed to the provider before its result is known. */
    @Synchronized
    fun dispatchOperation(taskId: String, operationId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val existing = taskCache[taskId] ?: return false
        val dispatched = existing.dispatchOperation(operationId, nowMs) ?: return false
        putTask(dispatched)
        return taskCache[taskId]?.operations?.any {
            it.operationId == operationId && it.status == DurableOperationStatus.DISPATCHED
        } == true
    }

    /** Complete an operation; UNKNOWN is durable evidence that automatic replay is unsafe. */
    @Synchronized
    fun completeOperation(
        taskId: String,
        operationId: String,
        status: DurableOperationStatus,
        providerReference: String? = null,
        safeError: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val existing = taskCache[taskId] ?: return false
        val completed = existing.completeOperation(operationId, status, providerReference, safeError, nowMs) ?: return false
        putTask(completed)
        return taskCache[taskId]?.operations?.any {
            it.operationId == operationId && it.status == status
        } == true
    }

    /**
     * Records the opaque agent invocation itself as an effect boundary before
     * entering agent code. If the process dies before a definitive completion,
     * the run becomes UNKNOWN and cannot be replayed automatically.
     */
    @Synchronized
    fun beginAgentInvocation(taskId: String, runId: String, stepId: String, agentId: String, nowMs: Long = System.currentTimeMillis()): String? {
        val task = taskCache[taskId] ?: return null
        if (task.status != DurableTaskStatus.RUNNING || task.currentRunId != runId || task.currentStepId != stepId) return null
        val operationId = "agent-invocation:$runId:$stepId"
        val key = "agent-run:$runId:$stepId"
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$taskId|$runId|$stepId|$agentId".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val intent = DurableOperation(
            operationId = operationId,
            taskId = taskId,
            runId = runId,
            stepId = stepId,
            actionId = "opaque-agent-execution",
            idempotencyKey = key,
            payloadSha256 = digest,
            provider = "agent:${agentId.take(100)}",
            preparedAtMs = nowMs,
            updatedAtMs = nowMs,
        )
        if (!prepareOperation(taskId, intent, nowMs) ||
            !claimOperation(taskId, operationId, nowMs) ||
            !dispatchOperation(taskId, operationId, nowMs)
        ) return null
        return operationId
    }

    @Synchronized
    fun finishAgentInvocation(
        taskId: String,
        operationId: String,
        status: DurableOperationStatus,
        reason: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = completeOperation(
        taskId = taskId,
        operationId = operationId,
        status = status,
        safeError = reason.take(160),
        nowMs = nowMs,
    )

    /** Persist an observation with a due-time CAS; true confirms persistence, false means stale or rejected. */
    @Synchronized
    fun recordExternalOperationCheck(
        taskId: String,
        operationId: String,
        status: ExternalOperationStatus,
        nextPollAt: Long? = null,
        resultReference: String? = null,
        expectedNextPollAt: Long?,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val existing = taskCache[taskId] ?: return false
        val updated = existing.recordExternalOperationCheck(
            operationId = operationId,
            externalStatus = status,
            nextPollAt = nextPollAt,
            resultReference = resultReference,
            expectedNextPollAt = expectedNextPollAt,
            nowMs = nowMs
        ) ?: return false
        if (!putTask(updated, scheduleOutbox = status.isTerminal)) return false
        if (status.isTerminal) drainTaskOutbox() else reconcileExternalOperationWork(nowMs)
        return true
    }

    /** Stop automatic polling and persist a nonterminal system pause for manual recovery. */
    @Synchronized
    fun pauseExternalOperationForReconciliation(
        taskId: String,
        operationId: String,
        reason: ExternalOperationRecoveryIssue,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val existing = taskCache[taskId] ?: return false
        val paused = existing.pauseForExternalOperationReconciliation(
            operationId = operationId,
            reason = reason.name,
            nowMs = nowMs
        ) ?: return false
        putTask(paused)
        return taskCache[taskId]?.let {
            it.status == DurableTaskStatus.PAUSED &&
                it.externalOperations.any { operation ->
                    operation.operationId == operationId && operation.reconciliationRequiredReason == reason.name
                }
        } == true
    }

    /** Persists a safe execution checkpoint and the current plan step. */
    fun updateExecutionStep(
        taskId: String,
        stepId: String?,
        checkpointData: String = "",
        progressPercent: Int = -1,
        progressMessage: String = ""
    ) {
        updateTask(taskId) {
            updateStep(
                stepId = stepId,
                checkpointData = checkpointData,
                progressPercent = progressPercent,
                progressMessage = progressMessage
            ).appendTimeline(
                TaskTimelineEvent(
                    type = if (progressPercent == 0) TaskTimelineEventType.STEP_STARTED else TaskTimelineEventType.STEP_PROGRESS,
                    summary = safeTimelineText(progressMessage.ifBlank { "Execution progress updated" }),
                    runId = currentRunId,
                    stepId = stepId
                )
            )
        }
    }

    /**
     * Links an artifact produced by the currently running exact step. A caller
     * cannot attach an output to a stale run or a different step after recovery.
     */
    fun linkArtifact(taskId: String, artifactId: String, runId: String, stepId: String): Boolean {
        val task = getTask(taskId) ?: return false
        if (
            task.currentRunId != runId ||
            task.status != DurableTaskStatus.RUNNING ||
            task.plan.none { step ->
                step.id == stepId && step.runId == runId && step.status == TaskStepStatus.RUNNING
            }
        ) return false
        updateTask(taskId) {
            linkArtifact(artifactId).appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.ARTIFACT_CREATED,
                    summary = "Artifact linked to execution step",
                    runId = runId,
                    stepId = stepId
                )
            )
        }
        return true
    }

    /** Marks an individual plan step as complete while keeping the task running. */
    fun markStepCompleted(taskId: String, stepId: String) {
        updateTask(taskId) {
            completeStep(stepId).appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.STEP_COMPLETED,
                    summary = "Plan step completed",
                    runId = currentRunId,
                    stepId = stepId
                )
            )
        }
    }

    /** Records a failed plan step before the task-level recovery policy decides what to do. */
    fun markStepFailed(taskId: String, stepId: String, reason: String) {
        updateTask(taskId) {
            failStep(stepId, reason).appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.STEP_FAILED,
                    summary = "Plan step failed",
                    detail = safeTimelineText(reason),
                    runId = currentRunId,
                    stepId = stepId
                )
            )
        }
    }

    /**
     * Cancel a running or queued task.
     */
    fun cancel(taskId: String) {
        cancelTask(taskId, expectedStateVersion = null)
    }

    @Synchronized
    fun cancelTask(taskId: String, expectedStateVersion: Long?): Boolean {
        val existing = taskCache[taskId] ?: return false
        if (expectedStateVersion != null && existing.stateVersion != expectedStateVersion) return false
        if (existing.isTerminal) return false
        val cancelled = existing.cancel().appendTimeline(
            TaskTimelineEvent(
                type = TaskTimelineEventType.TASK_CANCELLED,
                summary = "Task cancelled by user or runtime",
                runId = existing.currentRunId,
                stepId = existing.currentStepId,
            )
        )
        putTask(cancelled)
        // Commit the terminal state before stopping work. If a worker races
        // with cancellation, its database read observes CANCELLED and cannot
        // claim a new run. The tag covers all sequential run names.
        WorkManager.getInstance(context).cancelAllWorkByTag(BackgroundWorkNames.durableTaskTag(taskId))
        Log.i(TAG, "AIRI DURABLE_TASK_CANCELLED id=$taskId")
        return true
    }

    /**
     * Update checkpoint data for a running task.
     * Call from inside a DurableTaskWorker to persist progress.
     */
    fun updateCheckpoint(taskId: String, checkpointData: String, progressPercent: Int = -1, progressMessage: String = "") {
        updateExecutionStep(
            taskId = taskId,
            stepId = getTask(taskId)?.currentStepId,
            checkpointData = checkpointData,
            progressPercent = progressPercent,
            progressMessage = progressMessage
        )
    }

    /**
     * Mark a task as completed with its final result.
     */
    fun markCompleted(taskId: String, result: String) {
        updateTask(taskId) {
            complete(result).appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.TASK_COMPLETED,
                    summary = "Task completed",
                    detail = safeTimelineText(result),
                    runId = currentRunId,
                    stepId = currentStepId
                )
            )
        }
        postCompletionNotification(taskId)
        Log.i(TAG, "AIRI DURABLE_TASK_COMPLETED id=$taskId")
    }

    /**
     * Mark a task as failed.
     */
    override fun markFailed(taskId: String, reason: String) {
        updateTask(taskId) {
            fail(reason).appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.TASK_FAILED,
                    summary = "Task failed",
                    detail = safeTimelineText(reason),
                    runId = currentRunId,
                    stepId = currentStepId
                )
            )
        }
        Log.w(TAG, "AIRI DURABLE_TASK_FAILED id=$taskId reason=$reason")
    }

    /** Keep a transient failure non-terminal while WorkManager retries it. */
    fun markRetrying(taskId: String, reason: String) {
        updateTask(taskId) {
            retry().appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.RECOVERY_ATTEMPTED,
                    summary = "Transient failure; retry scheduled",
                    detail = safeTimelineText(reason),
                    runId = currentRunId,
                    stepId = currentStepId
                )
            )
        }
        Log.w(TAG, "AIRI_DURABLE_TASK_RETRYING id=$taskId")
    }

    /**
     * Persist a stopped worker as paused. The current worker may have invoked a
     * side effect before cancellation, so this path must not auto-replay the task.
     * Explicit cancellation wins: only a task still RUNNING can be paused here.
     */
    fun markWorkerInterrupted(taskId: String, reason: String): Boolean {
        var marked = false
        updateTask(taskId) {
            if (status != DurableTaskStatus.RUNNING) return@updateTask this
            marked = true
            pauseAfterWorkerStop(reason).appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.TASK_PAUSED,
                    summary = "Worker stopped; task paused pending safe recovery",
                    detail = safeTimelineText(reason),
                    runId = currentRunId,
                    stepId = currentStepId
                )
            )
        }
        if (!marked) {
            Log.i(TAG, "AIRI_DURABLE_TASK_INTERRUPTION_NOT_REQUEUED id=$taskId")
        }
        return marked
    }


    /** Creates a task-owned approval request with an explicit expiry. */
    fun requestApproval(
        taskId: String,
        action: String,
        description: String,
        riskLevel: String,
        expiresInMs: Long = DEFAULT_APPROVAL_EXPIRY_MS,
        runId: String? = null,
        stepId: String? = null
    ): TaskApproval? {
        val task = getTask(taskId) ?: return null
        val resolvedRunId = runId ?: task.currentRunId
        val resolvedStepId = stepId ?: task.currentStepId
        if (
            resolvedRunId.isNullOrBlank() ||
            resolvedStepId.isNullOrBlank() ||
            task.currentRunId != resolvedRunId ||
            task.currentStepId != resolvedStepId ||
            task.status != DurableTaskStatus.RUNNING
        ) return null
        val now = System.currentTimeMillis()
        val approval = TaskApproval(
            id = java.util.UUID.randomUUID().toString().take(12),
            action = safeTimelineText(action),
            description = safeTimelineText(description),
            riskLevel = riskLevel,
            requestedAtMs = now,
            expiresAtMs = now + expiresInMs.coerceIn(MIN_APPROVAL_EXPIRY_MS, MAX_APPROVAL_EXPIRY_MS),
            runId = resolvedRunId,
            stepId = resolvedStepId
        )
        updateTask(taskId) {
            requestApproval(approval).appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.APPROVAL_REQUESTED,
                    summary = "Approval required: ${approval.action}",
                    detail = approval.description,
                    runId = approval.runId,
                    stepId = approval.stepId,
                    recordedAtMs = now
                )
            )
        }
        return approval
    }

    /**
     * Persists a one-shot continuation and pauses the exact task/run/step before
     * its side effect begins. Invalid or cross-owned continuation records are
     * rejected rather than being coerced into a new execution.
     */
    @Synchronized
    fun pauseForApproval(taskId: String, approvalId: String, continuation: ApprovalContinuation): Boolean {
        val task = taskCache[taskId] ?: return false
        val now = System.currentTimeMillis()
        val paused = task.pauseForApproval(approvalId, continuation, now) ?: return false
        putTask(
            paused.appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.APPROVAL_PAUSED,
                    summary = "Execution paused for approval",
                    runId = paused.currentRunId,
                    stepId = paused.currentStepId,
                    recordedAtMs = now
                )
            )
        )
        // The old foreground run is suspended at this boundary. Release its OS
        // lease so the approved continuation can acquire a fresh lease under
        // the resumed run identity before any side effect is invoked.
        releaseExecutionLease(taskId)
        return true
    }

    /**
     * Claims an approved continuation exactly once. The claimed state is saved
     * before the caller invokes any connector, so double approval taps, stale
     * callbacks, and process-restored UI cannot duplicate the side effect.
     */
    @Synchronized
    fun claimApprovedContinuation(approvalId: String): ApprovalContinuation? {
        val task = taskCache.values.firstOrNull { candidate ->
            candidate.approvalContinuations.any { it.approvalId == approvalId }
        } ?: return null
        val now = System.currentTimeMillis()
        val claimedPair = task.claimApprovedContinuation(approvalId, nowMs = now) ?: return null
        val (resumed, claimed) = claimedPair
        if (!executionRollout.mayStartNewExecution() ||
            !acquireExecutionLease(resumed, claimed.runId, acquireProjectWriteLock = true)
        ) return null
        try {
            putTask(
                resumed.appendTimeline(
                    TaskTimelineEvent(
                        type = TaskTimelineEventType.APPROVAL_RESUMED,
                        summary = "Approved action claimed for exact-step resume",
                        runId = claimed.runId,
                        stepId = claimed.stepId,
                        recordedAtMs = now
                    )
                )
            )
        } catch (error: Throwable) {
            releaseExecutionLease(task.id)
            throw error
        }
        return claimed
    }

    /**
     * Approved continuations eligible for process-recovery resume. Pending,
     * denied, expired, consumed, and malformed records are intentionally absent.
     */
    fun approvedConnectorContinuationApprovalIds(nowMs: Long = System.currentTimeMillis()): List<String> =
        approvedContinuationApprovalIds(nowMs) {
            it.invocation != null && it.projectFileWrite == null && it.calendarCreate == null && it.deviceAction == null
        }

    /** Approved local file writes are recovered only by the project-file runtime. */
    fun approvedProjectFileWriteApprovalIds(nowMs: Long = System.currentTimeMillis()): List<String> =
        approvedContinuationApprovalIds(nowMs) {
            it.invocation == null && it.projectFileWrite != null && it.calendarCreate == null && it.deviceAction == null
        }

    /** Approved calendar inserts are recovered only by the typed calendar runtime. */
    fun approvedCalendarCreateApprovalIds(nowMs: Long = System.currentTimeMillis()): List<String> =
        approvedContinuationApprovalIds(nowMs) {
            it.invocation == null && it.projectFileWrite == null && it.calendarCreate != null && it.deviceAction == null
        }

    /** Approved device continuations eligible for process-recovery resume. */
    fun approvedDeviceActionApprovalIds(nowMs: Long = System.currentTimeMillis()): List<String> =
        approvedContinuationApprovalIds(nowMs) {
            it.invocation == null &&
                it.projectFileWrite == null &&
                it.calendarCreate == null &&
                it.deviceAction != null
        }

    /** Approved terminal/file continuations eligible for process-recovery resume. */
    fun approvedExternalContentApprovalIds(nowMs: Long = System.currentTimeMillis()): List<String> =
        approvedContinuationApprovalIds(nowMs) {
            it.invocation == null && it.projectFileWrite == null && it.calendarCreate == null &&
                it.deviceAction == null && (it.terminalAction != null || it.fileWrite != null)
        }

    /** Read-only preflight used to select the typed runtime before an atomic claim. */
    fun continuationForApproval(approvalId: String): ApprovalContinuation? =
        taskCache.values.firstNotNullOfOrNull { task ->
            task.approvalContinuations.firstOrNull { it.approvalId == approvalId }
        }

    private fun approvedContinuationApprovalIds(
        nowMs: Long,
        kindMatches: (ApprovalContinuation) -> Boolean
    ): List<String> = taskCache.values.flatMap { task ->
        task.approvalContinuations.mapNotNull { continuation ->
            val approval = task.approvals.firstOrNull { it.id == continuation.approvalId }
            continuation.approvalId.takeIf {
                kindMatches(continuation) &&
                    continuation.status == ApprovalContinuationStatus.PENDING &&
                    !continuation.isExpired(nowMs) &&
                    approval?.status == TaskApprovalStatus.APPROVED &&
                    approval.expiresAtMs > nowMs &&
                    task.status == DurableTaskStatus.PAUSED
            }
        }
    }

    /** Returns the durable approval, including ownership metadata, when it exists. */
    fun findApproval(approvalId: String): Pair<DurableTask, TaskApproval>? =
        taskCache.values.firstNotNullOfOrNull { task ->
            task.approvals.firstOrNull { it.id == approvalId }?.let { approval -> task to approval }
        }

    /** Read-only authority projection consumed by Chat, Trust Center, and GenUI. */
    fun approvalProjection(
        approvalId: String,
        nowMs: Long = System.currentTimeMillis(),
    ): ApprovalUiProjection? = findApproval(approvalId)?.let { (task, approval) ->
        ApprovalUiProjection.from(task, approval, nowMs)
    }

    /**
     * Single decision entry point for UI surfaces. Notes and alternatives are
     * bounded before persistence; the model/UI cannot grant authorization by
     * returning a string or Boolean.
     */
    @Synchronized
    fun decideApproval(
        request: ApprovalDecisionRequest,
        scope: ApprovalGrantScope = ApprovalGrantScope.ONCE,
    ): Boolean {
        val note = request.boundedNote()
        val reason = when (request.decision) {
            ApprovalDecisionRequest.Decision.APPROVE -> note
            ApprovalDecisionRequest.Decision.DENY -> note.ifBlank { "User denied approval" }
            ApprovalDecisionRequest.Decision.ALTERNATIVE -> {
                val alternative = request.boundedAlternative()
                if (alternative == null) "Alternative planning requested" else "Alternative planning requested: $alternative"
            }
        }
        return decideApproval(
            approvalId = request.approvalId,
            status = if (request.decision == ApprovalDecisionRequest.Decision.APPROVE) {
                TaskApprovalStatus.APPROVED
            } else {
                TaskApprovalStatus.DENIED
            },
            scope = scope,
            reason = reason,
        )
    }

    /**
     * Local-calendar authorizer. The calendar runtime must verify exact task,
     * mission, project, run, step, descriptor hashes and policy after atomic
     * claim and before one provider insert attempt.
     */
    fun isClaimedCalendarContinuation(
        continuationId: String,
        taskId: String,
        missionId: String,
        projectId: String?,
        runId: String,
        stepId: String,
        proposalId: String,
        titleHash: String,
        scheduleHash: String,
        calendarPolicy: String,
        idempotencyKey: String
    ): Boolean {
        val task = taskCache[taskId] ?: return false
        val continuation = task.approvalContinuations.firstOrNull { it.id == continuationId }
            ?: return false
        val calendar = continuation.calendarCreate ?: return false
        return continuation.invocation == null &&
            continuation.projectFileWrite == null &&
            continuation.deviceAction == null &&
            continuation.status == ApprovalContinuationStatus.CLAIMED &&
            continuation.taskId == taskId &&
            continuation.missionId == missionId &&
            continuation.projectId == projectId &&
            continuation.runId == runId &&
            continuation.stepId == stepId &&
            calendar.proposalId == proposalId &&
            calendar.titleHash == titleHash &&
            calendar.scheduleHash == scheduleHash &&
            calendar.calendarPolicy == calendarPolicy &&
            calendar.idempotencyKey == idempotencyKey
    }

    /**
     * Connector-side authorizer for a claimed continuation. A connector must
     * call this before performing an approved side effect; matching the ID alone
     * is insufficient because stale/replayed inputs must fail closed.
     */
    fun isClaimedConnectorContinuation(
        continuationId: String,
        taskId: String,
        missionId: String,
        projectId: String?,
        runId: String,
        stepId: String,
        connectorId: String,
        action: String,
        idempotencyKey: String,
        params: Map<String, String> = emptyMap(),
    ): Boolean {
        val task = taskCache[taskId] ?: return false
        val continuation = task.approvalContinuations.firstOrNull { it.id == continuationId }
            ?: return false
        val invocation = continuation.invocation ?: return false
        return continuation.projectFileWrite == null &&
            continuation.calendarCreate == null &&
            continuation.deviceAction == null &&
            continuation.status == ApprovalContinuationStatus.CLAIMED &&
            continuation.taskId == taskId &&
            continuation.missionId == missionId &&
            continuation.projectId == projectId &&
            continuation.runId == runId &&
            continuation.stepId == stepId &&
            invocation.connectorId == connectorId &&
            invocation.action == action &&
            invocation.idempotencyKey == idempotencyKey &&
            invocation.params == params
    }

    /**
     * Device-side authorizer for a claimed continuation. The Android bridge
     * must match durable coordinates and hashes before invoking a side effect;
     * display text or a Boolean approval is never sufficient.
     */
    fun isClaimedDeviceActionContinuation(
        continuationId: String,
        taskId: String,
        missionId: String,
        projectId: String?,
        runId: String,
        stepId: String,
        toolName: String,
        packageName: String,
        targetFingerprint: String,
        argumentsHash: String,
        idempotencyKey: String,
    ): Boolean {
        val task = taskCache[taskId] ?: return false
        val continuation = task.approvalContinuations.firstOrNull { it.id == continuationId }
            ?: return false
        val device = continuation.deviceAction ?: return false
        return continuation.invocation == null &&
            continuation.projectFileWrite == null &&
            continuation.calendarCreate == null &&
            continuation.status == ApprovalContinuationStatus.CLAIMED &&
            continuation.taskId == taskId &&
            continuation.missionId == missionId &&
            continuation.projectId == projectId &&
            continuation.runId == runId &&
            continuation.stepId == stepId &&
            device.toolName == toolName &&
            device.packageName == packageName &&
            device.targetFingerprint == targetFingerprint &&
            device.argumentsHash == argumentsHash &&
            device.idempotencyKey == idempotencyKey
    }

    /** Authorizes a claimed terminal/file continuation immediately before dispatch. */
    fun isClaimedExternalContentContinuation(
        continuationId: String,
        taskId: String,
        missionId: String,
        projectId: String?,
        runId: String,
        stepId: String,
        toolName: String,
        filenameHash: String,
        contentHash: String?,
        overwrite: Boolean?,
        idempotencyKey: String,
    ): Boolean {
        val task = taskCache[taskId] ?: return false
        val continuation = task.approvalContinuations.firstOrNull { it.id == continuationId } ?: return false
        val terminal = continuation.terminalAction
        val file = continuation.fileWrite
        val coordinates = continuation.status == ApprovalContinuationStatus.CLAIMED &&
            continuation.taskId == taskId && continuation.missionId == missionId && continuation.projectId == projectId &&
            continuation.runId == runId && continuation.stepId == stepId
        return continuation.invocation == null && continuation.projectFileWrite == null && continuation.calendarCreate == null &&
            continuation.deviceAction == null && coordinates &&
            ((terminal != null && file == null && toolName == terminal.toolName && filenameHash == terminal.commandHash &&
                contentHash == null && overwrite == null && idempotencyKey == terminal.idempotencyKey) ||
                (file != null && terminal == null && toolName == file.toolName && filenameHash == file.filenameHash &&
                    contentHash == file.contentHash && overwrite == file.overwrite && idempotencyKey == file.idempotencyKey))
    }

    /**
     * Validates that a connector execution context belongs to one persisted
     * task/run/step in the declared project. It intentionally does not grant
     * approval; side-effecting connectors still require their claimed
     * continuation authorizer before invocation.
     */
    fun ownsConnectorExecution(
        taskId: String,
        missionId: String,
        projectId: String,
        runId: String,
        stepId: String
    ): Boolean {
        val task = taskCache[taskId] ?: return false
        return MissionKernel.ownsConnectorExecution(
            task = task,
            missionId = missionId,
            projectId = projectId,
            runId = runId,
            stepId = stepId
        )
    }

    /** Completes the one-shot continuation after its claimed connector call returns. */
    @Synchronized
    fun finishApprovalContinuation(
        continuationId: String,
        outcome: String,
        succeeded: Boolean
    ): Boolean {
        val task = taskCache.values.firstOrNull { candidate ->
            candidate.approvalContinuations.any { it.id == continuationId }
        } ?: return false
        val now = System.currentTimeMillis()
        val finished = task.finishContinuation(continuationId, outcome, succeeded, now) ?: return false
        val continuation = finished.approvalContinuations.first { it.id == continuationId }
        putTask(
            finished.appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.APPROVAL_CONTINUATION_COMPLETED,
                    summary = if (succeeded) "Approved action completed" else "Approved action failed",
                    detail = safeTimelineText(outcome),
                    runId = continuation.runId,
                    stepId = continuation.stepId,
                    recordedAtMs = now
                )
            )
        )
        return true
    }

    /** Decides a pending approval. Expired approvals cannot be granted. */
    @Synchronized
    fun decideApproval(
        approvalId: String,
        status: TaskApprovalStatus,
        scope: ApprovalGrantScope = ApprovalGrantScope.ONCE,
        reason: String = ""
    ): Boolean {
        val task = taskCache.values.firstOrNull { candidate ->
            candidate.approvals.any { it.id == approvalId }
        } ?: return false
        val current = task.approvals.first { it.id == approvalId }
        val now = System.currentTimeMillis()
        val resolvedStatus = if (current.status != TaskApprovalStatus.PENDING) {
            return false
        } else if (current.expiresAtMs <= now) {
            TaskApprovalStatus.EXPIRED
        } else {
            status
        }
        updateTask(task.id) {
            decideApproval(
                approvalId = approvalId,
                status = resolvedStatus,
                scope = scope,
                reason = safeTimelineText(reason),
                nowMs = now
            ).appendTimeline(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.APPROVAL_DECIDED,
                    summary = "Approval ${resolvedStatus.name.lowercase()}: ${current.action}",
                    detail = safeTimelineText(reason),
                    runId = current.runId,
                    stepId = current.stepId,
                    recordedAtMs = now
                )
            )
        }
        return resolvedStatus == status
    }

    /** Marks stale pending approvals expired and returns their count. */
    fun expireApprovals(nowMs: Long = System.currentTimeMillis()): Int {
        var expired = 0
        taskCache.values.forEach { task ->
            task.approvals
                .filter { it.status == TaskApprovalStatus.PENDING && it.expiresAtMs <= nowMs }
                .forEach { approval ->
                    if (decideApproval(approval.id, TaskApprovalStatus.EXPIRED, reason = "Approval expired")) {
                        expired++
                    }
                }
        }
        return expired
    }

    fun pendingApprovals(): List<Pair<DurableTask, TaskApproval>> {
        expireApprovals()
        return taskCache.values.flatMap { task ->
            task.approvals
                .filter { it.status == TaskApprovalStatus.PENDING }
                .map { approval -> task to approval }
        }.sortedBy { (_, approval) -> approval.requestedAtMs }
    }

    /** Appends a sanitised task-owned event suitable for replay. */
    fun recordTimeline(
        taskId: String,
        type: TaskTimelineEventType,
        summary: String,
        detail: String = "",
        runId: String? = null,
        stepId: String? = null
    ) {
        updateTask(taskId) {
            appendTimeline(
                TaskTimelineEvent(
                    type = type,
                    summary = safeTimelineText(summary),
                    detail = safeTimelineText(detail),
                    runId = runId ?: currentRunId,
                    stepId = stepId ?: currentStepId
                )
            )
        }
    }

    /**
     * Exports bounded, content-free task progress metadata for an explicitly
     * enabled continuity transport. This does not expose task input, result,
     * checkpoint, approval detail, timeline text, diagnostics, or artifacts.
     */
    fun continuitySnapshots(limit: Int = MAX_CONTINUITY_SNAPSHOTS): List<TaskContinuitySnapshot> =
        taskCache.values
            .sortedByDescending { it.updatedAtMs }
            .take(limit.coerceIn(1, MAX_CONTINUITY_SNAPSHOTS))
            .map(TaskContinuitySnapshot::from)

    /**
     * Applies a newer remote progress snapshot only to a task already owned by
     * this device. A remote RUNNING state is represented locally as PAUSED so
     * the receiver never starts duplicate execution without an explicit resume.
     */
    fun mergeContinuitySnapshot(snapshot: TaskContinuitySnapshot): ContinuityMergeResult {
        if (snapshot.schemaVersion != TaskContinuitySnapshot.SCHEMA_VERSION) {
            return ContinuityMergeResult.UnsupportedSchema
        }
        val local = getTask(snapshot.taskId) ?: return ContinuityMergeResult.UnknownTask
        if (snapshot.updatedAtMs <= local.updatedAtMs) return ContinuityMergeResult.LocalNewer
        if (local.status == DurableTaskStatus.RUNNING) return ContinuityMergeResult.LocalExecutionActive
        if (
            snapshot.status in setOf(
                DurableTaskStatus.PAUSED_PROVIDER,
                DurableTaskStatus.PAUSED_BUDGET,
                DurableTaskStatus.WAITING_EXTERNAL,
                DurableTaskStatus.WAITING_TIMER,
                DurableTaskStatus.READY_FOR_CONTINUATION
            ) || snapshot.plan.any {
                it.status == TaskStepStatus.WAITING_EXTERNAL || it.status == TaskStepStatus.WAITING_TIMER
            }
        ) return ContinuityMergeResult.RemoteRequiresLocalReconciliation

        val remoteSteps = snapshot.plan.associateBy { it.id }
        val remoteStatus = if (snapshot.status == DurableTaskStatus.RUNNING) {
            DurableTaskStatus.PAUSED
        } else {
            snapshot.status
        }
        val merged = local.copy(
            status = remoteStatus,
            updatedAtMs = snapshot.updatedAtMs,
            currentRunId = snapshot.currentRunId,
            currentStepId = snapshot.currentStepId,
            progressPercent = snapshot.progressPercent,
            executionNode = snapshot.executionNode,
            plan = local.plan.map { localStep ->
                remoteSteps[localStep.id]?.let { remoteStep ->
                    localStep.copy(
                        status = remoteStep.status,
                        startedAtMs = remoteStep.startedAtMs,
                        completedAtMs = remoteStep.completedAtMs
                    )
                } ?: localStep
            }
        ).appendTimeline(
            TaskTimelineEvent(
                type = TaskTimelineEventType.CONTINUITY_MERGED,
                summary = "Newer task progress received from another device",
                runId = snapshot.currentRunId,
                stepId = snapshot.currentStepId,
                recordedAtMs = snapshot.updatedAtMs
            )
        )
        putTask(merged)
        return ContinuityMergeResult.Merged(remoteWasRunning = snapshot.status == DurableTaskStatus.RUNNING)
    }

    /** Get a task by ID. */
    override fun getTask(taskId: String): DurableTask? = taskCache[taskId]

    /**
     * Canonical event commits may advance the aggregate stateVersion outside this manager's cache.
     * Reload the committed JSON snapshot before the next manager mutation can attempt a stale CAS.
     */
    @Synchronized
    fun reconcileCanonicalTaskState(taskId: String): Boolean {
        val cached = taskCache[taskId] ?: return false
        val persisted = taskStore.loadTask(taskId) ?: return false
        if (persisted.stateVersion <= cached.stateVersion) return false
        taskCache[taskId] = persisted
        if (persisted.status != DurableTaskStatus.RUNNING) releaseExecutionLease(taskId)
        emitUpdate()
        return true
    }

    /** All non-terminal tasks (QUEUED, RUNNING, PAUSED). */
    fun activeTasks(): List<DurableTask> =
        taskCache.values.filter { !it.isTerminal }

    /** All completed tasks (most recent first). */
    fun completedTasks(): List<DurableTask> =
        taskCache.values.filter { it.isTerminal }
            .sortedByDescending { it.finishedAtMs }

    /**
     * Rebuilds due external status checks from persisted task state. WorkManager
     * names include the saved due time, so repeated startup reconciliation is
     * idempotent; provider adapters that are not registered are left untouched.
     */
    @Synchronized
    fun reconcileExternalOperationWork(nowMs: Long = System.currentTimeMillis()): ExternalOperationSchedulingSummary {
        val plan = ExternalOperationRecoveryCoordinator.plan(taskCache.values.toList(), nowMs)
        var scheduled = 0
        var missingAdapter = 0
        var needsReconciliation = 0
        var scheduleFailures = 0
        plan.actions.forEach { action ->
            when (action) {
                is ExternalOperationRecoveryAction.ScheduleStatusCheck -> {
                    val currentTask = taskCache[action.taskId]
                    if (currentTask == null || currentTask.status !in setOf(
                            DurableTaskStatus.WAITING_EXTERNAL,
                            DurableTaskStatus.WAITING_TIMER
                        )
                    ) {
                        return@forEach
                    }
                    val operation = currentTask.externalOperations
                        .firstOrNull { it.operationId == action.operationId }
                    if (operation == null || ExternalOperationPollerRegistry.get(operation.externalProvider) == null) {
                        missingAdapter++
                    } else {
                        runCatching {
                            externalOperationWorkScheduler.schedule(
                                taskId = action.taskId,
                                operationId = action.operationId,
                                runAtMs = action.runAtMs,
                                nowMs = nowMs
                            )
                        }.onSuccess { scheduled++ }
                            .onFailure { error ->
                                scheduleFailures++
                                Log.e(TAG, "Could not enqueue external status check operationId=${action.operationId}", error)
                            }
                    }
                }
                is ExternalOperationRecoveryAction.ScheduleCancellation -> {
                    val currentTask = taskCache[action.taskId]
                    val operation = currentTask?.externalOperations?.firstOrNull { it.operationId == action.operationId }
                    if (currentTask == null || operation == null) return@forEach
                    if (ExternalOperationPollerRegistry.get(operation.externalProvider) == null) {
                        missingAdapter++
                        if (pauseExternalOperationForReconciliation(
                                action.taskId,
                                action.operationId,
                                ExternalOperationRecoveryIssue.CANCELLATION_UNAVAILABLE,
                                nowMs,
                            )
                        ) needsReconciliation++
                    } else {
                        runCatching {
                            externalOperationWorkScheduler.schedule(
                                taskId = action.taskId,
                                operationId = action.operationId,
                                runAtMs = action.runAtMs,
                                nowMs = nowMs,
                                cancelExternal = true,
                                expectedPollAtMs = action.expectedPollAtMs,
                            )
                        }.onSuccess { scheduled++ }
                            .onFailure { error ->
                                scheduleFailures++
                                Log.e(TAG, "Could not enqueue external cancellation operationId=${action.operationId}", error)
                            }
                    }
                }
                is ExternalOperationRecoveryAction.NeedsReconciliation -> {
                    val operation = taskCache[action.taskId]?.externalOperations
                        ?.firstOrNull { it.operationId == action.operationId }
                    if (action.reason == ExternalOperationRecoveryIssue.OPERATION_DEADLINE_REACHED &&
                        operation?.timeoutPolicy?.action == ExternalOperationTimeoutAction.REPORT_FAILURE_TO_TASK
                    ) {
                        if (recordExternalOperationCheck(
                                taskId = action.taskId,
                                operationId = action.operationId,
                                status = ExternalOperationStatus.FAILED,
                                expectedNextPollAt = operation.nextPollAt,
                                nowMs = nowMs,
                            )
                        ) needsReconciliation++
                    } else if (pauseExternalOperationForReconciliation(
                            action.taskId,
                            action.operationId,
                            action.reason,
                            nowMs
                        )
                    ) needsReconciliation++
                }
            }
        }
        return ExternalOperationSchedulingSummary(
            scheduled = scheduled,
            missingAdapter = missingAdapter,
            needsReconciliation = needsReconciliation,
            scheduleFailures = scheduleFailures
        )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Internal
    // ─────────────────────────────────────────────────────────────────────────

    private fun safeTimelineText(value: String): String {
        val normalized = value.replace(Regex("\\s+"), " ").trim().take(MAX_TIMELINE_TEXT_CHARS)
        return if (SENSITIVE_TIMELINE_PATTERN.containsMatchIn(normalized)) "Sensitive detail redacted" else normalized
    }

    @Synchronized
    private fun putTask(task: DurableTask, scheduleOutbox: Boolean = false): Boolean {
        if (!initializationComplete) {
            Log.w(TAG, "Durable task persistence is still initializing; mutation skipped id=${task.id}")
            return false
        }
        persistenceBlockedReason?.let { reason ->
            Log.w(TAG, "Durable task persistence unavailable; mutation skipped reason=$reason id=${task.id}")
            return false
        }
        val previous = taskCache[task.id]
        val versioned = task.copy(
            stateVersion = when {
                previous == null -> task.stateVersion.coerceAtLeast(1L)
                task.stateVersion <= previous.stateVersion -> previous.stateVersion + 1L
                else -> task.stateVersion
            }
        )
        val normalized = MissionKernel.normalize(task).copy(stateVersion = versioned.stateVersion)
        require(MissionKernel.validate(normalized) is MissionOwnershipValidation.Valid) {
            "Durable task ownership invariant rejected for task=${task.id}"
        }
        // Room commit precedes cache publication; a failed commit leaves the cache unchanged.
        runCatching {
            taskStore.persist(
                task = normalized,
                scheduleOutbox = scheduleOutbox,
                expectedStateVersion = previous?.stateVersion,
            )
        }.onFailure { error ->
            Log.e(TAG, "Durable task mutation rejected id=${task.id}; cache unchanged", error)
        }.getOrElse { return false }
        taskCache[normalized.id] = normalized
        if (normalized.status != DurableTaskStatus.RUNNING) releaseExecutionLease(normalized.id)
        recordExecutionSignals(previous, normalized)
        emitUpdate()
        return true
    }

    private fun recordExecutionSignals(previous: DurableTask?, current: DurableTask) {
        val elapsed = (current.updatedAtMs - current.startedAtMs).coerceAtLeast(0L)
        fun unknownOperationCount(task: DurableTask?): Int = task?.let {
            it.externalOperations.count { operation -> operation.externalStatus == ExternalOperationStatus.UNKNOWN } +
                it.operations.count { operation -> operation.status == DurableOperationStatus.UNKNOWN }
        } ?: 0
        val signals = buildList {
            if (previous?.status == DurableTaskStatus.RUNNING && current.status in setOf(
                    DurableTaskStatus.PAUSED, DurableTaskStatus.PAUSED_BUDGET,
                    DurableTaskStatus.PAUSED_PROVIDER, DurableTaskStatus.WAITING_EXTERNAL,
                    DurableTaskStatus.WAITING_TIMER
                )) add(RolloutSignal.PAUSE)
            if (current.timeline.size > (previous?.timeline?.size ?: 0) &&
                current.timeline.lastOrNull()?.type == TaskTimelineEventType.RECOVERY_ATTEMPTED
            ) add(RolloutSignal.RECOVERY)
            if (previous != null && previous.currentRunId != current.currentRunId &&
                previous.status != DurableTaskStatus.RUNNING && current.status == DurableTaskStatus.RUNNING
            ) add(RolloutSignal.REPLAY)
            if (unknownOperationCount(current) > unknownOperationCount(previous)) add(RolloutSignal.UNKNOWN)
        }
        signals.distinct().forEach { signal ->
            runCatching { executionRollout.record(signal, elapsed) }
                .onFailure { error -> Log.w(TAG, "Could not persist bounded execution metric $signal", error) }
        }
    }

    @Synchronized
    private fun updateTask(taskId: String, transform: DurableTask.() -> DurableTask) {
        val existing = taskCache[taskId] ?: return
        putTask(existing.transform())
    }

    private fun emitUpdate() {
        _tasks.value = DurableTaskSchedulingPolicy.order(taskCache.values)
    }

    private fun submitToWorkManager(task: DurableTask) {
        val constraints = DurableTaskWorkPolicy.constraints(task).let { policy ->
            Constraints.Builder().apply {
                if (policy.requiresNetwork) setRequiredNetworkType(NetworkType.CONNECTED)
                if (policy.requiresCharging) setRequiresCharging(true)
            }.build()
        }

        // The run identity is deterministic for a persisted queued task. A
        // WorkManager retry keeps this input/run ID; a later run gets a new
        // suffix after the previous run is committed to Room.
        val runId = scheduledRunId(task)
        val inputBuilder = Data.Builder()
            .putString(DurableTaskWorker.KEY_TASK_ID, task.id)
            .putString(DurableTaskWorker.KEY_RUN_ID, runId)
        (task.currentStepId ?: task.plan.firstOrNull {
            it.status == TaskStepStatus.PENDING || it.status == TaskStepStatus.PAUSED
        }?.id)?.let { stepId ->
            inputBuilder.putString(DurableTaskWorker.KEY_STEP_ID, stepId)
        }
        val inputData = inputBuilder.build()

        val request = OneTimeWorkRequestBuilder<DurableTaskWorker>()
            .setConstraints(constraints)
            .setInputData(inputData)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
            .addTag(task.agentId)
            .addTag(BackgroundWorkNames.durableTaskTag(task.id))
            .build()

        WorkManager.getInstance(context)
            .enqueueUniqueWork(
                BackgroundWorkNames.durableTask(task.id, runId),
                androidx.work.ExistingWorkPolicy.KEEP,
                request
            )
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Room persistence and conservative legacy import
    // ─────────────────────────────────────────────────────────────────────────

    @Synchronized
    private fun loadFromDisk() {
        val source = java.io.File(context.filesDir, "durable_tasks.json")

        fun applyLoaded(result: DurableTaskRoomLoadResult) {
            val list = result.tasks
            val normalizedTasks = list.map(MissionKernel::normalize)
            normalizedTasks.forEach { task ->
                require(MissionKernel.validate(task) is MissionOwnershipValidation.Valid) {
                    "Persisted task ownership validation failed for id=${task.id}"
                }
            }
            normalizedTasks.forEach { taskCache[it.id] = it }
            emitUpdate()
            persistenceBlockedReason = null
            Log.i(
                TAG,
                "Loaded ${taskCache.size} tasks from Room; imported=${result.importedNow} " +
                    "source_retained=${result.sourceJsonRetained} source_sha256=${result.sourceSha256.take(12)}"
            )
        }

        val firstAttempt = runCatching {
            taskStore.importLegacyJsonAndLoad(source).also(::applyLoaded)
        }
        firstAttempt.onSuccess {
            initializationComplete = true
            return
        }
        val error = firstAttempt.exceptionOrNull() ?: return
        run {
            // An unreadable source can be quarantined without data loss. Keep
            // Room failures fail-closed because they require a separate repair.
            val legacyStore = DurableTaskFileStore(source, taskJsonCodec)
            val sourceRead = runCatching { legacyStore.read() }.getOrNull()
            val quarantined = if (sourceRead is DurableTaskFileReadResult.Invalid) {
                legacyStore.quarantineInvalidDocument()
            } else {
                null
            }
            if (quarantined != null) {
                // Retry immediately against the now-clean active path. Requiring
                // a process restart here created a permanent lock after a
                // recoverable legacy import failure.
                val recovered = runCatching {
                    taskStore.importLegacyJsonAndLoad(source).also(::applyLoaded)
                }
                recovered.onSuccess {
                    initializationComplete = true
                    Log.w(TAG, "Task source quarantined and Room reopened in this session; retained_copy=${quarantined.name}")
                    return
                }
                persistenceBlockedReason = "legacy-source-quarantine-recovery-failed"
                Log.e(
                    TAG,
                    "Task source quarantined but clean Room recovery failed; retained_copy=${quarantined.name}",
                    recovered.exceptionOrNull()
                )
            } else {
                persistenceBlockedReason = "legacy-import-or-room-verification-failed"
                Log.e(
                    TAG,
                    "Task import/Room verification failed; mutations remain blocked until recovery " +
                        "(${error.javaClass.simpleName})",
                    error
                )
            }
        }
        initializationComplete = true
    }

    /** Dispatch committed enqueue intents idempotently; WorkManager stays outside the DB transaction. */
    @Synchronized
    private fun drainTaskOutbox() {
        taskStore.pendingOutbox().sortedWith(
            compareByDescending<DurableTaskOutboxEntity> { taskCache[it.taskId]?.priority ?: DurableTaskSchedulingPolicy.DEFAULT_PRIORITY }
                .thenBy { taskCache[it.taskId]?.queuedAtMs ?: it.createdAtMs }
        ).forEach { event ->
            if (event.command != DurableTaskOutboxEntity.COMMAND_SCHEDULE_TASK) return@forEach
            val task = taskCache[event.taskId]
            if (task == null || task.status != DurableTaskStatus.QUEUED) {
                taskStore.recordOutboxAttempt(event.eventId)
                return@forEach
            }
            runCatching { submitToWorkManager(task) }
                .onSuccess { taskStore.markOutboxDispatched(event.eventId) }
                .onFailure { error ->
                    taskStore.recordOutboxAttempt(event.eventId)
                    Log.e(TAG, "Task outbox dispatch deferred id=${event.eventId}", error)
                }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Notifications
    // ─────────────────────────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AIRI Background Tasks",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress of long-running AIRI tasks"
                setShowBadge(true)
            }
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun postCompletionNotification(taskId: String) {
        val task = taskCache[taskId] ?: return
        if (!task.showNotification) return

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("AIRI task complete")
            .setContentText(task.title)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        nm.notify(taskId.hashCode(), notification)
    }

    companion object {
        private const val CHANNEL_ID = "airi_tasks_channel"
         const val MAX_TIMELINE_TEXT_CHARS = 480
        const val MAX_CONTINUITY_SNAPSHOTS = 250
        private const val MIN_APPROVAL_EXPIRY_MS = 10_000L
        private const val DEFAULT_APPROVAL_EXPIRY_MS = 5 * 60_000L
        private const val MAX_APPROVAL_EXPIRY_MS = 24 * 60 * 60_000L
        private val SENSITIVE_TIMELINE_PATTERN = Regex(
            "(?i)(api[_ -]?key|password|secret|authorization|bearer\\s+[a-z0-9._-]+)"
        )
        fun scheduledRunId(task: DurableTask): String = "${task.id}-run-${task.runs.size + 1}"
        fun workName(taskId: String, runId: String) = BackgroundWorkNames.durableTask(taskId, runId)
        /** Legacy task-only name retained for inspection/migration callers. */
        fun workName(taskId: String) = BackgroundWorkNames.durableTask(taskId)
    }
}

/**
 * WorkManager worker that executes a [DurableTask].
 *
 * Reads the task from [DurableTaskManager], invokes the appropriate
 * sub-agent via [SubAgentRegistry], and writes the result back.
 */
class DurableTaskWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.failure()
        val requestedStepId = inputData.getString(KEY_STEP_ID)
        val manager = com.airi.assistant.core.ServiceLocator.durableTaskManager
        val task = manager.getTask(taskId) ?: return Result.failure()
        if (task.status != DurableTaskStatus.QUEUED || task.isTerminal) return Result.success()
        // Emergency stop blocks only new starts. Keep the durable task queued;
        // WorkManager retry allows it to resume after the switch is released.
        if (!manager.mayStartNewExecution()) {
            manager.recordExecutionRolloutSignal(RolloutSignal.PAUSE, 0)
            return Result.retry()
        }
        // Existing scheduled work from an older app version may not include a
        // run key. Give that request a deterministic compatibility key. A
        // WorkManager retry is a distinct bounded execution run under the same
        // unique chain, identified by runAttemptCount.
        val scheduledRunId = inputData.getString(KEY_RUN_ID)
            ?: "${task.id}-legacy-run-${task.runs.size + 1}"
        val requestedRunId = "$scheduledRunId-attempt-${runAttemptCount + 1}"
        Log.i(TAG, "DurableTaskWorker starting taskId=$taskId runId=$requestedRunId attempt=$runAttemptCount")

        val lease = runCatching {
            DurableTaskExecutionBoundary.claim(
                task = if (requestedStepId == null || requestedStepId == task.currentStepId) task
                else task.copy(currentStepId = requestedStepId),
                runId = requestedRunId,
            )
        }.getOrElse { error ->
            Log.w(TAG, "DurableTaskWorker rejected unsafe step claim taskId=$taskId: ${error.message}")
            return Result.failure()
        }
        val durableLeaseCoordinator = TaskLeaseCoordinator(AiriDatabase.getDatabase(applicationContext))
        val durableLease = durableLeaseCoordinator.claim(
            taskId = taskId,
            taskRunId = lease.runId,
            stepId = lease.stepId,
            ownerId = "worker-${android.os.Process.myPid()}",
            stateVersion = task.stateVersion,
        ) ?: run {
            Log.w(TAG, "DurableTaskWorker rejected stale or concurrent lease taskId=$taskId")
            return if (manager.getTask(taskId)?.status == DurableTaskStatus.QUEUED) Result.retry() else Result.success()
        }
        if (!manager.beginRun(taskId, lease.runId, lease.stepId)) {
            durableLeaseCoordinator.release(durableLease)
            Log.w(TAG, "DurableTaskWorker declined non-queued or duplicate run taskId=$taskId")
            return if (manager.getTask(taskId)?.status == DurableTaskStatus.QUEUED) Result.retry() else Result.success()
        }
        manager.updateCheckpoint(taskId, lease.checkpointData, 0, "Starting step ${lease.stepId}…")
        var executionId = taskId
        var traceAdapter: com.airi.assistant.agent.subagent.SubAgentTraceAdapter? = null
        var agentInvocationOperationId: String? = null
        return try {
            val current = manager.getTask(taskId) ?: return Result.failure()
            executionId = current.currentRunId ?: taskId
            com.airi.assistant.core.ExecutionStatusBus.onGraphStarted(
                goalDescription = current.title.take(160),
                totalNodes = current.plan.size.coerceAtLeast(1),
                executionId = executionId,
                sessionId = current.projectId ?: taskId,
                taskId = taskId,
                runId = current.currentRunId,
                stepId = current.currentStepId,
            )
            val context = com.airi.assistant.agent.subagent.SubAgentContext(
                sessionId = current.projectId ?: taskId,
                userId = current.ownerId,
                projectId = current.projectId,
                worldState = emptyMap(),
                grantedPermissions = emptyList(),
                parentTaskId = taskId,
                nestingDepth = 0,
                dependencyResults = current.checkpointData.takeIf { it.isNotBlank() }
                    ?.let { mapOf("checkpoint" to it) } ?: emptyMap(),
                executionId = executionId,
                parentId = current.currentStepId,
                actionId = current.currentStepId ?: taskId,
            )
            val registry = com.airi.assistant.agent.subagent.SubAgentRegistry
            val agent = registry.authorizedAgent(current.agentId, context)
                ?: registry.authorizedAgent("research_agent", context)
                ?: error("No authorized agent found for id=${current.agentId}")
            var finalResult = ""
            var failure: String? = null
            traceAdapter = com.airi.assistant.agent.subagent.SubAgentTraceAdapter(
                context = context,
                agentId = agent.capability.agentId,
            )
            val executionInput = if (DurableTaskContinuationInput.shouldUse(current)) {
                DurableTaskContinuationInput.build(current)
            } else current.input
            agentInvocationOperationId = manager.beginAgentInvocation(
                taskId = taskId,
                runId = current.currentRunId ?: error("Missing durable run identity"),
                stepId = current.currentStepId ?: error("Missing durable step identity"),
                agentId = agent.capability.agentId,
            ) ?: error("Could not durably claim the agent invocation; refusing to execute")
            agent.execute(executionInput, context).collect { event ->
                traceAdapter?.accept(event)
                when (event) {
                    is com.airi.assistant.agent.subagent.AgentEvent.Complete -> finalResult = event.result
                    is com.airi.assistant.agent.subagent.AgentEvent.Failed -> failure = event.reason
                    is com.airi.assistant.agent.subagent.AgentEvent.Progress ->
                        manager.updateCheckpoint(taskId, current.checkpointData, event.percentComplete, event.message)
                    else -> Unit
                }
            }
            failure?.let { error(it) }
            if (finalResult.isBlank()) error("Agent completed without a result")
            if (!manager.finishAgentInvocation(
                    taskId,
                    requireNotNull(agentInvocationOperationId),
                    DurableOperationStatus.SUCCEEDED,
                )
            ) error("Could not durably record agent completion")
            manager.markCompleted(taskId, finalResult)
            com.airi.assistant.core.ExecutionStatusBus.onGraphCompleted(success = true, executionId = executionId)
            Result.success()
        } catch (e: CancellationException) {
            // WorkManager may stop a worker when constraints change or the
            // platform reclaims execution. Persist a paused state, not an
            // automatic replay, because prior side effects may be ambiguous.
            // DurableTaskManager.cancel() writes CANCELLED before cancellation,
            // so markWorkerInterrupted will not resurrect an explicit cancel.
            agentInvocationOperationId?.let { operationId ->
                manager.finishAgentInvocation(taskId, operationId, DurableOperationStatus.UNKNOWN, "worker-cancelled")
            }
            manager.markWorkerInterrupted(
                taskId = taskId,
                reason = e.message ?: "Worker execution interrupted"
            )
            // Preserve a typed cancellation in the execution trace before propagating it.
            traceAdapter?.cancelled()
            com.airi.assistant.core.ExecutionStatusBus.onGraphCancelled(executionId)
            throw e
        } catch (e: Throwable) {
            Log.e(TAG, "DurableTaskWorker failed taskId=$taskId: ${e.message}", e)
            agentInvocationOperationId?.let { operationId ->
                manager.finishAgentInvocation(
                    taskId,
                    operationId,
                    DurableOperationStatus.UNKNOWN,
                    e.message ?: "agent-outcome-unknown",
                )
            }
            traceAdapter?.accept(
                com.airi.assistant.agent.subagent.AgentEvent.Failed(
                    reason = e.message ?: "durable task failed",
                    errorCode = "durable_task_failed",
                )
            )
            com.airi.assistant.core.ExecutionStatusBus.onGraphCompleted(success = false, executionId = executionId)
            com.airi.assistant.core.ServiceLocator.crashReporter.reportDurableTaskCrash(taskId, task.agentId, e)
            // A provider/connector may have accepted an effect before the
            // coroutine observed the failure. Retrying the opaque agent prompt
            // would replay that effect. Reconciliation must decide first.
            val latest = manager.getTask(taskId)
            if (latest != null && !DurableTaskRetryPolicy.mayReplayAgent(latest)) {
                manager.markWorkerInterrupted(
                    taskId = taskId,
                    reason = "Execution outcome is unknown; reconciliation required before retry",
                )
                return Result.failure()
            }
            if (runAttemptCount < MAX_RETRIES) {
                manager.markRetrying(taskId, e.message ?: "transient task failure")
                Result.retry()
            } else {
                manager.markFailed(taskId, e.message ?: "unknown task failure")
                Result.failure()
            }
        } finally {
            durableLeaseCoordinator.release(durableLease)
        }
    }

    companion object {
        const val KEY_TASK_ID  = "task_id"
        const val KEY_RUN_ID   = "run_id"
        const val KEY_STEP_ID  = "step_id"
        private const val TAG  = "DurableTaskWorker"
        private const val MAX_RETRIES = 2
    }
}
