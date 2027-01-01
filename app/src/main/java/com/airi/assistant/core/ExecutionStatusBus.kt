package com.airi.assistant.core

import android.util.Log
import com.airi.assistant.execution.privacy.PrivacyGuard
import com.airi.assistant.runtime.profiler.FlowPressureMonitor
import com.airi.assistant.ui.viewmodel.AgentState
import com.airi.assistant.ui.viewmodel.ExecutionStage
import com.airi.assistant.ui.viewmodel.FinalAnswerUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/**
 * ExecutionStatusBus — decoupled live execution status channel.
 *
 * ── PURPOSE ───────────────────────────────────────────────────────────────────
 * Bridges the active execution layer (AgentLoop and production orchestrators)
 * with the UI layer (ChatViewModel) without introducing a direct dependency.
 *
 * Pattern: singleton observable bus.
 *   - Writers: AgentLoop, ProductionAgentOrchestrator, recovery/repatch controllers
 *   - Readers: ChatViewModel (collects via viewModelScope.launch)
 *
 * ── WHY NOT INJECT DIRECTLY ───────────────────────────────────────────────────
 * Execution producers run outside the ViewModel lifecycle. A static bus avoids
 * coupling those producers to a particular UI owner while keeping the consumer
 * loosely coupled.
 *
 * ── THREAD SAFETY ─────────────────────────────────────────────────────────────
 * MutableStateFlow is thread-safe. All update methods are safe to call from any
 * dispatcher (Dispatchers.IO, Default, or Main).
 */
object ExecutionStatusBus {

    private const val TAG = "ExecutionStatusBus"
    /** Executions whose trace is retained; set through [TraceRetention]. */
    @Volatile internal var maxTraceHistory = 32
    /** Timeline entries kept per execution; set through [TraceRetention]. */
    @Volatile internal var maxTraceEntries = ExecutionTraceBuffer.DEFAULT_MAX_ENTRIES

    /** Request/response phases, fed by accepted trace events plus the model-request and output signals. */
    val responseLifecycle = ResponseLifecycle()

    private val _status = MutableStateFlow(AgentState())
    private val _trace = MutableStateFlow<List<ExecutionTraceEvent>>(emptyList())
    private val traceLock = Any()
    private val traceHistory = linkedMapOf<String, List<ExecutionTraceEvent>>()
    private val traceBuffers = linkedMapOf<String, ExecutionTraceBuffer>()
    /** Per-execution model calls (Part 5 §3.4); lives and is evicted with the execution's trace. */
    private val modelTurnStore = mutableMapOf<String, MutableList<com.airi.assistant.ai.agent.trace.ModelTurnRecord>>()
    // Tool admission is queried both inside and outside traceLock by terminal
    // callbacks. A concurrent map prevents two executions from racing on the
    // registry while each lifecycle remains synchronized internally.
    private val toolTraceLifecycles = ConcurrentHashMap<String, ExecutionToolTraceLifecycle>()
    private val terminalExecutions = mutableSetOf<String>()
    /** Started-tool metadata carried forward to its terminal event. */
    private val toolTraceContexts = mutableMapOf<String, MutableMap<String, ToolTraceContext>>()
    /** Live-only approval correlation; durable records remain free of runtime/UI state. */
    private val approvalOwners = mutableMapOf<String, String>()
    private val approvalActionOwners = mutableMapOf<String, String>()

    // : Wrap status with FlowPressureMonitor to detect slow collectors.
    // monitorFlow wraps the Flow at the read-side; _status remains a MutableStateFlow
    // for internal writes. Backpressure events log to RuntimeProfiler ().
    val status: StateFlow<AgentState> = _status.asStateFlow()
    /** Ordered, bounded, user-safe summaries for the active execution trace. */
    val trace: StateFlow<List<ExecutionTraceEvent>> = _trace.asStateFlow()

    /** Snapshot retained by execution identity, even after another run becomes active. */
    fun traceSnapshot(executionId: String): List<ExecutionTraceEvent> = synchronized(traceLock) {
        if (executionId.isBlank()) emptyList()
        else traceHistory[executionId]?.toList()
            ?: traceBuffers[executionId]?.snapshot().orEmpty()
    }

    /** Reason codes (and counts) of events the buffer refused for [executionId]; empty when none were dropped. */
    fun traceRejections(executionId: String): Map<String, Int> = synchronized(traceLock) {
        traceBuffers[executionId]?.rejectionCounts().orEmpty()
    }
    private val _modelTurnTicks = MutableStateFlow(0L)

    /** Increments whenever a model turn is recorded, so live views can refresh between trace events. */
    val modelTurnTicks: StateFlow<Long> = _modelTurnTicks.asStateFlow()

    /** Model calls recorded for [executionId], oldest first; empty when none or unknown. */
    fun modelTurns(executionId: String): List<com.airi.assistant.ai.agent.trace.ModelTurnRecord> =
        synchronized(traceLock) {
            if (executionId.isBlank()) emptyList() else modelTurnStore[executionId]?.toList().orEmpty()
        }

    /** Per-execution total with billed and estimated amounts kept in separate currency buckets. */
    fun executionCost(executionId: String): com.airi.assistant.ai.agent.trace.ExecutionCostSummary {
        val turns = modelTurns(executionId)
        return com.airi.assistant.ai.agent.trace.aggregateExecutionCosts(
            turns,
            historyTruncated = turns.size >= com.airi.assistant.ai.agent.trace.ModelTurnSteps.MAX_TURNS,
        )
    }

    /**
     * Records one model call of an open execution. Kept outside [trace] on purpose: the plan panel
     * and the older log screens render every raw trace event, and a model call is not a step there.
     * Dropped silently for an unknown or finished execution and once the per-run cap is reached.
     */
    fun recordModelTurn(executionId: String, record: com.airi.assistant.ai.agent.trace.ModelTurnRecord) {
        var pendingEvent: AgentEvent? = null
        synchronized(traceLock) {
            if (!isOpenExecutionLocked(executionId)) return
            val list = modelTurnStore.getOrPut(executionId) { mutableListOf() }
            if (list.size >= com.airi.assistant.ai.agent.trace.ModelTurnSteps.MAX_TURNS) return
            val safeRecord = record.copy(
                // Model ids such as "anthropic/claude-..." or "meta-llama/..." legitimately contain "/".
                providerId = safeModelIdentifier(record.providerId),
                modelId = safeModelIdentifier(record.modelId),
                requestedProviderId = safeModelIdentifier(record.requestedProviderId),
                requestedModelId = safeModelIdentifier(record.requestedModelId),
                toolChoice = record.toolChoice.takeIf { it in setOf("auto", "required") } ?: "auto",
                finishReason = safeIdentifier(record.finishReason).uppercase(),
                usageSource = safeIdentifier(record.usageSource),
                fallbackReason = record.fallbackReason?.let { PrivacyGuard.redactForTrace(it, 120) },
            )
            list += safeRecord
            // The turn belongs to the execution that recorded it, not to whichever run is currently
            // the single visible status owner (two concurrent executions would swap sessions).
            val ownerSession = traceBuffers[executionId]?.snapshot()
                ?.firstOrNull { it.sessionId.isNotBlank() }?.sessionId
                ?: _status.value.sessionId.takeIf { _status.value.executionId == executionId }.orEmpty()
            // Bridge only the sanitized copy, never the caller-owned record.
            pendingEvent = AgentEvent.modelTurn(executionId, ownerSession, safeRecord)
        }
        // Emit outside traceLock so a slow subscriber can never block trace producers.
        pendingEvent?.let { AgentEventBus.emit(it) }
        _modelTurnTicks.update { it + 1 }
    }

    // Wrapped version for collectors that want pressure detection:
    val monitoredStatus = FlowPressureMonitor.monitorFlow("ExecutionStatusBus", _status)

    // ── Write API (called by UCL / orchestrators) ─────────────────────────────

    /** Signal that a DAG graph execution has started. */
    fun onGraphStarted(
        goalDescription: String,
        totalNodes: Int,
        executionId: String,
        sessionId: String = "",
        taskId: String? = null,
        runId: String? = null,
        stepId: String? = null,
        messageId: Long? = null,
    ) {
        if (executionId.isBlank()) {
            safeLog { Log.w(TAG, "EXEC_STATUS_REJECTED missing executionId") }
            return
        }
        synchronized(traceLock) {
            _status.update {
                sanitizeAgentState(AgentState(
                    isWorking             = true,
                    currentAction         = "Planning",
                    totalSteps            = totalNodes,
                    activeGoalDescription = PrivacyGuard.redactForTrace(goalDescription, 1_000),
                    executionId           = executionId,
                    sessionId             = sessionId,
                    nodesTotal            = totalNodes,
                    executionStage        = ExecutionStage.PLANNING
                ))
            }
            traceBuffers[executionId] = ExecutionTraceBuffer(maxTraceEntries).also {
                it.begin(
                    executionId = executionId,
                    sessionId = sessionId,
                    identity = ExecutionTraceIdentity(taskId, runId, stepId, messageId),
                )
            }
            toolTraceLifecycles[executionId] = ExecutionToolTraceLifecycle().also { it.begin(executionId) }
            toolTraceContexts[executionId] = mutableMapOf()
            modelTurnStore.remove(executionId)
            terminalExecutions.remove(executionId)
            traceHistory[executionId] = emptyList()
            while (traceHistory.size > maxTraceHistory) {
                val evicted = traceHistory.keys.first()
                traceHistory.remove(evicted)
                traceBuffers.remove(evicted)
                toolTraceLifecycles.remove(evicted)
                toolTraceContexts.remove(evicted)
                modelTurnStore.remove(evicted)
                terminalExecutions.remove(evicted)
            }
        }
        appendTrace(
            executionId,
            ExecutionTraceKind.EXECUTION_STARTED,
            "Execution started",
            goalDescription,
            machineTag = "execution_started",
        )
        appendTrace(executionId, ExecutionTraceKind.PLANNING, "Planning task", goalDescription, machineTag = "planning")
        safeLog { Log.i(TAG, "EXEC_STATUS_PLANNING goalChars=${goalDescription.length} nodes=$totalNodes") }
    }

    /** Signal that a specific node wave has started executing. */
    fun onWaveStarted(
        nodeIds: List<String>,
        nodeActions: List<String>,
        executionId: String = "",
    ) {
        statusUpdate { current ->
            if (!belongsToActiveExecution(current, executionId)) return@statusUpdate current
            current.copy(
                executionStage  = ExecutionStage.EXECUTING,
                activeNodeId    = nodeIds.firstOrNull() ?: "",
                activeNodeAction = nodeActions.firstOrNull() ?: "",
                currentAction   = nodeActions.joinToString(", ").take(80)
            )
        }
        if (isOpenExecution(executionId)) {
            nodeIds.forEachIndexed { index, nodeId ->
                appendTrace(
                    executionId,
                    ExecutionTraceKind.STEP_STARTED,
                    "Executing step",
                    nodeActions.getOrNull(index),
                    actionId = nodeId,
                    machineTag = "step_started",
                )
            }
        }
    }

    /** Signal that a node has completed successfully. */
    fun onNodeCompleted(
        nodeId: String,
        nodesCompleted: Int,
        executionId: String = "",
    ) {
        statusUpdate { current ->
            if (!belongsToActiveExecution(current, executionId)) return@statusUpdate current
            current.copy(
                nodesCompleted = nodesCompleted,
                currentStep    = nodesCompleted,
                activeNodeId   = nodeId
            )
        }
        if (isOpenExecution(executionId)) {
            appendTrace(
                executionId,
                ExecutionTraceKind.STEP_COMPLETED,
                "Step completed",
                nodeId,
                actionId = nodeId,
                machineTag = "step_completed",
            )
        }
    }

    /** Pause the owning execution until the user decides a durable side effect. */
    fun onApprovalWaiting(
        executionId: String,
        actionId: String,
        interruptId: String,
        actionDescription: String,
        expiresAtMs: Long? = null,
    ) {
        synchronized(traceLock) {
            if (!isOpenExecution(executionId) || actionId.isBlank() || interruptId.isBlank()) return
            val toolName = toolTraceLifecycles[executionId]?.toolName(executionId, actionId) ?: return
            toolTraceLifecycles[executionId]?.requestApproval(executionId, actionId, toolName)
            approvalOwners[interruptId] = executionId
            approvalActionOwners[interruptId] = actionId
            if (_status.value.executionId == executionId) {
                _status.update { current ->
                    sanitizeAgentState(if (!belongsToActiveExecution(current, executionId)) current else current.copy(
                        isWorking = false,
                        currentAction = "Waiting for approval",
                        waitingForApproval = true,
                        approvalInterruptId = interruptId,
                        activeNodeAction = actionDescription.take(120),
                    ))
                }
            }
            val context = toolTraceContexts[executionId]?.get(actionId)
            appendTrace(
                executionId = executionId,
                kind = ExecutionTraceKind.WAITING_FOR_APPROVAL,
                summary = "Approval required",
                detail = buildString {
                    append(actionDescription.take(160))
                    expiresAtMs?.let { append("; expiresAtMs=$it") }
                },
                actionId = actionId,
                machineTag = "approval_waiting",
                parentId = context?.parentId,
                inputParams = context?.inputParams.orEmpty(),
            )
        }
    }

    /** Resume only the execution that owns the exact approval interrupt. */
    fun onApprovalResumed(executionId: String, interruptId: String) {
        synchronized(traceLock) {
            if (!isOpenExecution(executionId) || approvalOwners[interruptId] != executionId) return
            approvalOwners.remove(interruptId)
            val actionId = approvalActionOwners.remove(interruptId) ?: return
            val toolName = toolTraceLifecycles[executionId]?.toolName(executionId, actionId) ?: return
            toolTraceLifecycles[executionId]?.decideApproval(executionId, actionId, toolName, approved = true)
            // Without this record the timeline keeps the action paused after it has resumed.
            appendTrace(
                executionId = executionId,
                kind = ExecutionTraceKind.APPROVAL_APPROVED,
                summary = "Approval granted",
                actionId = actionId,
                machineTag = "approval_approved",
                parentId = toolTraceContexts[executionId]?.get(actionId)?.parentId,
            )
            if (_status.value.executionId == executionId) {
                _status.update { current ->
                    sanitizeAgentState(if (!belongsToActiveExecution(current, executionId) || current.approvalInterruptId != interruptId) current else current.copy(
                        isWorking = true,
                        currentAction = "Resuming approved action",
                        waitingForApproval = false,
                        approvalInterruptId = "",
                    ))
                }
            }
        }
    }

    /** Resume a live approval using only its durable approval identifier. */
    fun onApprovalResumed(interruptId: String) {
        val executionId = synchronized(traceLock) { approvalOwners[interruptId] } ?: return
        onApprovalResumed(executionId, interruptId)
    }

    /** Close a pending approval as a user rejection/cancellation. */
    fun onApprovalCancelled(executionId: String, actionId: String, interruptId: String, reason: String) {
        synchronized(traceLock) {
            if (!isOpenExecution(executionId) || approvalOwners[interruptId] != executionId) return
            approvalOwners.remove(interruptId)
            approvalActionOwners.remove(interruptId)
            val toolName = toolTraceLifecycles[executionId]?.toolName(executionId, actionId)
            if (toolName != null) toolTraceLifecycles[executionId]?.decideApproval(executionId, actionId, toolName, approved = false)
            terminalExecutions += executionId
            if (_status.value.executionId == executionId) {
                _status.update { current ->
                    sanitizeAgentState(if (!belongsToActiveExecution(current, executionId) || current.approvalInterruptId != interruptId) current else current.copy(
                        isWorking = false,
                        executionStage = ExecutionStage.CANCELLED,
                        currentAction = "Approval cancelled",
                        waitingForApproval = false,
                        approvalInterruptId = "",
                    ))
                }
            }
            appendTrace(
                executionId,
                ExecutionTraceKind.APPROVAL_CANCELLED,
                "Approval cancelled",
                reason.take(160),
                actionId = actionId,
                machineTag = "approval_cancelled",
                allowTerminal = true,
            )
        }
    }

    /** Cancel a live approval using only its durable approval identifier. */
    fun onApprovalCancelled(interruptId: String, actionId: String, reason: String) {
        val executionId = synchronized(traceLock) { approvalOwners[interruptId] } ?: return
        onApprovalCancelled(executionId, actionId, interruptId, reason)
    }

    /** Close a pending approval as a timeout; it is never reported as success. */
    fun onApprovalTimedOut(executionId: String, actionId: String, interruptId: String, reason: String = "Approval expired") {
        synchronized(traceLock) {
            if (!isOpenExecution(executionId) || approvalOwners[interruptId] != executionId) return
            approvalOwners.remove(interruptId)
            approvalActionOwners.remove(interruptId)
            val toolName = toolTraceLifecycles[executionId]?.toolName(executionId, actionId)
            if (toolName != null) toolTraceLifecycles[executionId]?.decideApproval(executionId, actionId, toolName, approved = false)
            terminalExecutions += executionId
            if (_status.value.executionId == executionId) {
                _status.update { current ->
                    sanitizeAgentState(if (!belongsToActiveExecution(current, executionId) || current.approvalInterruptId != interruptId) current else current.copy(
                        isWorking = false,
                        executionStage = ExecutionStage.FAILED,
                        currentAction = "Approval expired",
                        waitingForApproval = false,
                        approvalInterruptId = "",
                    ))
                }
            }
            appendTrace(
                executionId,
                ExecutionTraceKind.APPROVAL_TIMEOUT,
                "Approval expired",
                reason.take(160),
                actionId = actionId,
                errorCode = "approval_timeout",
                machineTag = "approval_timeout",
                allowTerminal = true,
            )
        }
    }

    /** Timeout a live approval using only its durable approval identifier. */
    fun onApprovalTimedOut(interruptId: String, actionId: String, reason: String = "Approval expired") {
        // Keep the historical three-argument executionId/actionId/interruptId
        // call shape unambiguous for callers compiled against the old API.
        if (_status.value.executionId == interruptId && _status.value.approvalInterruptId == reason) {
            onApprovalTimedOut(interruptId, actionId, reason, "Approval expired")
            return
        }
        val executionId = synchronized(traceLock) { approvalOwners[interruptId] } ?: return
        onApprovalTimedOut(executionId, actionId, interruptId, reason)
    }

    /**
     * Adds a tool start event only when it belongs to the active execution and
     * has a fresh action identity. The dispatcher must pass the execution id it
     * received from the execution runtime; this method never infers it from UI state.
     */
    fun onToolStarted(
        executionId: String,
        actionId: String,
        toolName: String,
        detail: String? = null,
        inputParams: Map<String, String> = emptyMap(),
        parentId: String? = null,
    ) {
        com.airi.assistant.ui.activity.TaskHistory.noteTarget(executionId, actionId, toolName, inputParams)
        synchronized(traceLock) {
            if (!isOpenExecution(executionId) ||
                (_status.value.executionId == executionId && _status.value.cancellationRequested)
            ) return
            // Compatibility for older producers: preserve a truthful ordered
            // request/validation record rather than admitting an orphan start.
            val lifecycle = toolTraceLifecycles[executionId] ?: return
            if (lifecycle.toolName(executionId, actionId) == null) {
                onToolRequested(
                    executionId = executionId,
                    actionId = actionId,
                    toolName = toolName,
                    detail = "Legacy producer request.",
                    inputParams = inputParams,
                    parentId = parentId,
                )
                onToolValidated(executionId, actionId, toolName, passed = true, detail = "Legacy producer validation.")
            } else if (traceSnapshot(executionId).none {
                    it.actionId == actionId && it.kind == ExecutionTraceKind.TOOL_VALIDATED
                }) {
                onToolValidated(executionId, actionId, toolName, passed = true, detail = "Dispatcher admission validated.")
            }
            if (!isOpenExecution(executionId) ||
                (_status.value.executionId == executionId && _status.value.cancellationRequested) ||
                lifecycle.admitDispatched(executionId, actionId, toolName) != true
            ) {
                safeLog { Log.w(TAG, "TRACE_TOOL_START_REJECTED owner=${executionId.take(8)}") }
                return
            }
            val redactedParams = inputParams.mapValues { "[OMITTED]" }
            LiveStepStore.putInputs(
                executionId, actionId,
                inputParams.mapValues { PrivacyGuard.redactTraceField(it.key, it.value) },
            )
            toolTraceContexts[executionId]?.set(
                actionId,
                ToolTraceContext(toolName, redactedParams, parentId?.takeIf { it.isNotBlank() })
            )
            appendTrace(executionId, ExecutionTraceKind.TOOL_DISPATCHED, "Tool dispatched: $toolName", detail,
                actionId, machineTag = "tool_dispatched", parentId = parentId,
                inputParams = redactedParams, provenance = toolName, toolName = toolName)
            if (lifecycle.admitStart(executionId, actionId, toolName) != true) {
                safeLog { Log.w(TAG, "TRACE_TOOL_START_REJECTED_AFTER_DISPATCH owner=${executionId.take(8)}") }
                return
            }
            appendTrace(executionId, ExecutionTraceKind.TOOL_STARTED, "Running tool: $toolName", detail,
                actionId, machineTag = "tool_call", parentId = parentId, inputParams = redactedParams,
                provenance = toolName, toolName = toolName)
        }
    }

    /** Records tool selection before admission/start, preserving requested identity on denial. */
    fun onToolRequested(
        executionId: String,
        actionId: String,
        toolName: String,
        detail: String? = null,
        inputParams: Map<String, String> = emptyMap(),
        parentId: String? = null,
    ) {
        com.airi.assistant.ui.activity.TaskHistory.noteTarget(executionId, actionId, toolName, inputParams)
        synchronized(traceLock) {
            if (!isOpenExecution(executionId) ||
                toolTraceLifecycles[executionId]?.admitRequest(executionId, actionId, toolName) != true
            ) return
            LiveStepStore.putInputs(
                executionId, actionId,
                inputParams.mapValues { PrivacyGuard.redactTraceField(it.key, it.value) },
            )
            val redactedParams = inputParams.mapValues { "[OMITTED]" }
            toolTraceContexts[executionId]?.set(
                actionId,
                ToolTraceContext(toolName, redactedParams, parentId?.takeIf { it.isNotBlank() }),
            )
            appendTrace(
                executionId = executionId,
                kind = ExecutionTraceKind.TOOL_REQUESTED,
                summary = "Tool requested: $toolName",
                detail = detail,
                actionId = actionId,
                machineTag = "tool_requested",
                parentId = parentId,
                inputParams = redactedParams,
                provenance = toolName,
                toolName = toolName,
            )
        }
    }

    /** Records allowlist/schema/capability validation before approval or dispatch. */
    fun onToolValidated(
        executionId: String,
        actionId: String,
        toolName: String,
        passed: Boolean,
        detail: String? = null,
        errorCode: String? = null,
    ) {
        synchronized(traceLock) {
            if (!isOpenExecution(executionId) ||
                toolTraceLifecycles[executionId]?.admitValidated(executionId, actionId, toolName, passed) != true
            ) return
            appendTrace(
                executionId = executionId,
                kind = ExecutionTraceKind.TOOL_VALIDATED,
                summary = if (passed) "Tool validated: $toolName" else "Tool validation rejected: $toolName",
                detail = detail,
                actionId = actionId,
                errorCode = if (passed) null else errorCode ?: "tool_validation_failed",
                machineTag = if (passed) "tool_validated" else "tool_validation_rejected",
                toolName = toolName,
                status = if (passed) ExecutionTraceStatus.COMPLETED else ExecutionTraceStatus.FAILED,
            )
        }
    }

    /** Records bounded tool output before the result is returned to the model context. */
    fun onToolOutput(
        executionId: String,
        actionId: String,
        toolName: String,
        outputSummary: String,
        detail: String? = null,
        provenance: String? = null,
        parentId: String? = null,
    ) {
        synchronized(traceLock) {
            val toolLifecycle = toolTraceLifecycles[executionId]
            if (!isOpenExecution(executionId) ||
                toolLifecycle?.admitOutput(executionId, actionId, toolName) != true
            ) return
            LiveStepStore.putOutput(
                executionId, actionId,
                PrivacyGuard.redactForStorage(outputSummary, LiveStepStore.MAX_OUTPUT_CHARS),
            )
            appendTrace(
                executionId = executionId,
                kind = ExecutionTraceKind.TOOL_OUTPUT,
                summary = "Tool output: $toolName",
                detail = detail,
                actionId = actionId,
                machineTag = "tool_output",
                parentId = parentId,
                outputSummary = PrivacyGuard.redactForTrace(outputSummary, ExecutionTraceBuffer.MAX_DETAIL_CHARS),
                provenance = provenance ?: toolName,
                toolName = toolName,
            )
        }
    }

    /** Records that a terminal tool result was returned to the model context. */
    fun onToolResultReturned(
        executionId: String,
        actionId: String,
        toolName: String,
        detail: String? = null,
    ) {
        synchronized(traceLock) {
            if (!isOpenExecution(executionId) ||
                toolTraceLifecycles[executionId]?.toolName(executionId, actionId) != toolName
            ) return
            if (traceSnapshot(executionId).none {
                    it.actionId == actionId && it.kind in setOf(
                        ExecutionTraceKind.TOOL_COMPLETED,
                        ExecutionTraceKind.TOOL_FAILED,
                        ExecutionTraceKind.TOOL_UNKNOWN,
                        ExecutionTraceKind.TOOL_CANCELLED,
                    )
                }) return
            if (traceSnapshot(executionId).any {
                    it.actionId == actionId && it.kind == ExecutionTraceKind.RESULT_RETURNED
                }) return
            keepForViewing(executionId, actionId, detail)
            appendTrace(
                executionId = executionId,
                kind = ExecutionTraceKind.RESULT_RETURNED,
                summary = "Result returned: $toolName",
                detail = detail,
                actionId = actionId,
                machineTag = "result_returned",
                parentId = toolTraceContexts[executionId]?.get(actionId)?.parentId,
                provenance = toolName,
                toolName = toolName,
            )
        }
    }

    /** Records the ordered hand-off from tool result processing to the next model turn. */
    fun onNextModelRequest(executionId: String, detail: String? = null, actionId: String? = null) {
        if (!isOpenExecution(executionId)) return
        // The loop is about to ask the model again after a failed / unknown / cancelled tool: that is the
        // recovery attempt. Without this producer the success rule (which requires RECOVERING) could never
        // clear a failure, so every run that survived a failed tool was recorded as unsuccessful.
        synchronized(traceLock) {
            val snapshot = traceSnapshot(executionId)
            val lastFailure = snapshot.lastOrNull { it.kind in RECOVERABLE_FAILURE_KINDS }
            if (lastFailure != null &&
                snapshot.none { it.kind == ExecutionTraceKind.RECOVERING && it.sequence > lastFailure.sequence }
            ) {
                appendTrace(
                    executionId,
                    ExecutionTraceKind.RECOVERING,
                    "Recovering step",
                    "continuing after ${lastFailure.kind.name.lowercase()}",
                    actionId = lastFailure.actionId,
                    machineTag = "step_recovering",
                )
            }
        }
        appendTrace(
            executionId = executionId,
            kind = ExecutionTraceKind.NEXT_MODEL_REQUEST,
            summary = "Next model request",
            detail = detail,
            actionId = actionId,
            machineTag = "next_model_request",
        )
    }

    fun onVerificationStarted(executionId: String, actionId: String, detail: String? = null) {
        val admitted = synchronized(traceLock) {
            actionId == "final_answer" || run {
                val toolName = toolTraceLifecycles[executionId]?.toolName(executionId, actionId) ?: return@run false
                toolTraceLifecycles[executionId]?.requireVerification(executionId, actionId, toolName) == true
            }
        }
        if (admitted && isOpenExecution(executionId)) {
            appendTrace(executionId, ExecutionTraceKind.VERIFICATION_STARTED, "Verification started", detail,
                actionId = actionId, machineTag = "verification_started", parentId = actionId)
        }
    }

    fun onVerificationCompleted(
        executionId: String,
        actionId: String,
        passed: Boolean,
        detail: String? = null,
        errorCode: String? = null,
    ) {
        val admitted = synchronized(traceLock) {
            actionId == "final_answer" || run {
                val toolName = toolTraceLifecycles[executionId]?.toolName(executionId, actionId) ?: return@run false
                val completed = toolTraceLifecycles[executionId]?.completeVerification(
                    executionId, actionId, toolName, passed,
                ) == true
                if (completed) toolTraceContexts[executionId]?.remove(actionId)
                completed
            }
        }
        if (admitted && isOpenExecution(executionId)) {
            appendTrace(
                executionId = executionId,
                kind = if (passed) ExecutionTraceKind.VERIFICATION_PASSED else ExecutionTraceKind.VERIFICATION_FAILED,
                summary = if (passed) "Verification passed" else "Verification failed",
                detail = detail,
                actionId = actionId,
                machineTag = if (passed) "verification_passed" else "verification_failed",
                parentId = actionId,
                errorCode = errorCode,
            )
        }
    }

    /** Adds the single successful terminal event for an owned tool action. */
    fun onToolCompleted(
        executionId: String,
        actionId: String,
        toolName: String,
        durationMs: Long,
        detail: String? = null,
    ) = onToolTerminal(
        executionId = executionId,
        actionId = actionId,
        toolName = toolName,
        kind = ExecutionTraceKind.TOOL_COMPLETED,
        summaryPrefix = "Tool completed",
        durationMs = durationMs,
        detail = detail,
    )

    /** Adds the single failed terminal event for an owned tool action. */
    fun onToolFailed(
        executionId: String,
        actionId: String,
        toolName: String,
        durationMs: Long,
        detail: String? = null,
        errorCode: String? = null,
    ) = onToolTerminal(
        executionId = executionId,
        actionId = actionId,
        toolName = toolName,
        kind = ExecutionTraceKind.TOOL_FAILED,
        summaryPrefix = "Tool failed",
        durationMs = durationMs,
        detail = detail,
        errorCode = errorCode,
    )

    /** Record an indeterminate outcome when a dispatch may have reached an external system. */
    fun onToolUnknown(
        executionId: String,
        actionId: String,
        toolName: String,
        durationMs: Long,
        detail: String? = null,
        errorCode: String? = "outcome_unknown",
    ) = onToolTerminal(
        executionId = executionId,
        actionId = actionId,
        toolName = toolName,
        kind = ExecutionTraceKind.TOOL_UNKNOWN,
        summaryPrefix = "Tool outcome unknown",
        durationMs = durationMs,
        detail = detail,
        errorCode = errorCode,
    )

    /** Adds the single cancelled terminal event for an owned tool action. */
    fun onToolCancelled(
        executionId: String,
        actionId: String,
        toolName: String,
        durationMs: Long,
        detail: String? = null,
    ) = onToolTerminal(
        executionId = executionId,
        actionId = actionId,
        toolName = toolName,
        kind = ExecutionTraceKind.TOOL_CANCELLED,
        summaryPrefix = "Tool cancelled",
        durationMs = durationMs,
        detail = detail,
    )

    /** Signal that a node failed and recovery is in progress. */
    fun onNodeRecovering(
        nodeId: String,
        reason: String,
        retryCount: Int,
        executionId: String = "",
    ) {
        statusUpdate { current ->
            if (!belongsToActiveExecution(current, executionId)) return@statusUpdate current
            current.copy(
                executionStage = ExecutionStage.RECOVERING,
                activeNodeId   = nodeId,
                recoveryReason = reason.take(120),
                retryCount     = retryCount,
                waitingForApproval = false,
                approvalInterruptId = "",
                currentAction  = "Recovering: ${reason.take(60)}"
            )
        }
        if (isOpenExecution(executionId)) {
            appendTrace(executionId, ExecutionTraceKind.RECOVERING, "Recovering step", reason, actionId = nodeId, machineTag = "step_recovering")
        }
        safeLog { Log.i(TAG, "EXEC_STATUS_RECOVERING node=$nodeId attempt=$retryCount reasonChars=${reason.length}") }
    }

    /**
     * Report ج-5: record a decision as a finished step (INTENT / PLAN / VERIFY) so the trace shows
     * what was decided and checked, not only which tools ran. [kind] is "intent", "plan" or "verify".
     */
    /** On-device copy for the AIRI Computer; the durable trace keeps omitting details. */
    private fun keepForViewing(executionId: String, actionId: String, detail: String?) {
        if (detail.isNullOrBlank() || !LiveStepStore.get(executionId, actionId)?.output.isNullOrBlank()) return
        LiveStepStore.putOutput(executionId, actionId, PrivacyGuard.redactForStorage(detail, LiveStepStore.MAX_OUTPUT_CHARS))
    }

    fun onDecisionStep(executionId: String, kind: String, summary: String, detail: String? = null, success: Boolean = true) {
        if (!isOpenExecution(executionId)) return
        keepForViewing(executionId, "decision_$kind", listOfNotNull(summary, detail).joinToString("\n"))
        appendTrace(
            executionId,
            if (success) ExecutionTraceKind.STEP_COMPLETED else ExecutionTraceKind.TOOL_FAILED,
            summary,
            detail,
            actionId = "decision_$kind",
            machineTag = "decision_$kind",
        )
    }

    /** Signal that reflection is running post-graph. */
    fun onReflecting(executionId: String = "") {
        statusUpdate { current ->
            if (!belongsToActiveExecution(current, executionId)) current
            else current.copy(executionStage = ExecutionStage.REFLECTING, currentAction = "Analysing results...")
        }
        if (isOpenExecution(executionId)) {
            appendTrace(executionId, ExecutionTraceKind.REFLECTING, "Reviewing execution result")
        }
    }

    /** Signal graph completion. */
    fun onGraphCompleted(
        success: Boolean,
        executionId: String = "",
        failureCode: String? = null,
    ) {
        val stage = if (success) ExecutionStage.COMPLETED else ExecutionStage.FAILED
        var accepted = false
        var blockedByApproval = false
        var terminalTraceAccepted = false
        statusUpdate { current ->
            if (!belongsToActiveExecution(current, executionId) || executionId in terminalExecutions) {
                return@statusUpdate current
            }
            if (current.waitingForApproval) {
                blockedByApproval = true
                return@statusUpdate current
            }
            accepted = true
            synchronized(traceLock) { terminalExecutions += executionId }
            current.copy(
                isWorking      = false,
                executionStage = stage,
                currentAction  = if (success) "Done" else "Execution failed",
                activeNodeId   = "",
                activeNodeAction = "",
                waitingForApproval = false,
                approvalInterruptId = "",
            )
        }
        // The UI status is single-owner, but durable traces may outlive the
        // active UI execution. Close a known secondary execution in its own
        // trace without overwriting the active UI state.
        if (!blockedByApproval && !accepted && _status.value.executionId != executionId) {
            synchronized(traceLock) {
                if (executionId in traceBuffers && executionId !in terminalExecutions) {
                    terminalExecutions += executionId
                    terminalTraceAccepted = true
                }
            }
        }
        if (!blockedByApproval && (accepted || terminalTraceAccepted)) {
            appendTrace(
                executionId,
                if (success) ExecutionTraceKind.COMPLETED else ExecutionTraceKind.FAILED,
                if (success) "Execution completed" else "Execution failed",
                errorCode = if (success) null else failureCode?.ifBlank { "INTERNAL_ERROR" } ?: "INTERNAL_ERROR",
                machineTag = if (success) "execution_completed" else "execution_failed",
                allowTerminal = true,
            )
        }
        safeLog { Log.i(TAG, "EXEC_STATUS ${stage.name}") }
    }

    /**
     * Closes an execution that exceeded its deadline without collapsing the
     * outcome into a generic FAILED event. The UI still uses FAILED as its
     * terminal presentation, while the trace retains the machine-readable
     * timeout distinction and rejects all late events.
     */
    fun onGraphTimedOut(
        executionId: String,
        reason: String = "Execution timed out",
    ) {
        var traceAccepted = false
        var statusAccepted = false
        synchronized(traceLock) {
            if (isOpenExecution(executionId)) {
                // Transition UI state before marking terminal, in the same lock.
                // statusUpdate is reentrant on traceLock, preventing a late callback
                // from interleaving between the two operations.
                statusUpdate { current ->
                    if (!acceptsEvent(current.executionId, executionId) ||
                        current.executionStage in TERMINAL_STAGES
                    ) return@statusUpdate current
                    statusAccepted = true
                    current.copy(
                        isWorking = false,
                        executionStage = ExecutionStage.FAILED,
                        currentAction = "Execution timed out",
                        activeNodeId = "",
                        activeNodeAction = "",
                        cancellationRequested = false,
                        waitingForApproval = false,
                        approvalInterruptId = "",
                    )
                }
                terminalExecutions += executionId
                traceAccepted = true
            }
        }
        if (traceAccepted || statusAccepted) {
            appendTrace(
                executionId = executionId,
                kind = ExecutionTraceKind.TIMED_OUT,
                summary = "Execution timed out",
                detail = reason.take(160),
                errorCode = "execution_timeout",
                machineTag = "execution_timeout",
                allowTerminal = true,
            )
        }
        safeLog { Log.i(TAG, "EXEC_STATUS_TIMED_OUT") }
    }

    /**
     * Records the user's stop request without pretending that cancellation has
     * already completed. While this flag is set, late node/tool events for the
     * same execution are rejected until [onGraphCancelled] closes the owner.
     */
    fun onGraphCancellationRequested(executionId: String) {
        statusUpdate { current ->
            if (!acceptsEvent(current.executionId, executionId) ||
                !current.isWorking ||
                current.cancellationRequested
            ) {
                current
            } else {
                current.copy(
                    currentAction = "Stopping…",
                    cancellationRequested = true,
                )
            }
        }
        safeLog { Log.i(TAG, "EXEC_STATUS_CANCELLATION_REQUESTED") }
    }

    /** Records bounded SubAgent progress without exposing raw agent events to UI. */
    fun onSubAgentProgress(
        executionId: String,
        parentId: String?,
        actionId: String,
        agentId: String,
        stepName: String,
        message: String,
        percentComplete: Int,
    ) {
        if (!isOpenExecution(executionId) || actionId.isBlank()) return
        appendTrace(
            executionId = executionId,
            kind = ExecutionTraceKind.REASONING_NOTE,
            summary = stepName.takeIf { it.isNotBlank() }?.let { "Sub-agent progress: $it" } ?: "Sub-agent progress",
            detail = PrivacyGuard.redactTraceField("message", message).take(160),
            actionId = actionId,
            parentId = parentId,
            machineTag = "subagent_progress",
            inputParams = mapOf("percentComplete" to percentComplete.coerceIn(-1, 100).toString()),
            provenance = "subagent:${agentId.take(80)}",
        )
    }

    /** Adds bounded, redacted SubAgent output evidence to the owning action. */
    fun onSubAgentOutput(
        executionId: String,
        actionId: String,
        outputSummary: String,
        provenance: String,
        parentId: String? = null,
    ) {
        if (!isOpenExecution(executionId) || actionId.isBlank()) return
        LiveStepStore.putOutput(executionId, actionId, PrivacyGuard.redactForStorage(outputSummary, LiveStepStore.MAX_OUTPUT_CHARS))
        appendTrace(
            executionId = executionId,
            kind = ExecutionTraceKind.TOOL_OUTPUT,
            summary = "Sub-agent output",
            actionId = actionId,
            machineTag = "tool_output",
            outputSummary = outputSummary,
            provenance = provenance.take(80),
            parentId = parentId,
        )
    }

    /** Closes a SubAgent-owned plan step without claiming global execution success. */
    fun onSubAgentCompleted(
        executionId: String,
        actionId: String,
        agentId: String,
        durationMs: Long,
        parentId: String? = null,
    ) {
        if (!isOpenExecution(executionId) || actionId.isBlank()) return
        appendTrace(
            executionId = executionId,
            kind = ExecutionTraceKind.STEP_COMPLETED,
            summary = "Sub-agent completed: ${agentId.take(80)}",
            actionId = actionId,
            parentId = parentId,
            machineTag = "subagent_completed",
            durationMs = durationMs.coerceAtLeast(0L),
            provenance = "subagent:${agentId.take(80)}",
        )
    }

    /** Emits a typed SubAgent failure while leaving global graph ownership to UCL. */
    fun onSubAgentFailed(
        executionId: String,
        actionId: String,
        agentId: String,
        reason: String,
        errorCode: String,
        parentId: String? = null,
    ) {
        if (!isOpenExecution(executionId) || actionId.isBlank()) return
        keepForViewing(executionId, actionId, reason)
        appendTrace(
            executionId = executionId,
            kind = ExecutionTraceKind.TOOL_FAILED,
            summary = "Sub-agent failed: ${agentId.take(80)}",
            detail = PrivacyGuard.redactTraceField("reason", reason).take(160),
            actionId = actionId,
            parentId = parentId,
            machineTag = "subagent_failed",
            errorCode = errorCode.take(80),
            provenance = "subagent:${agentId.take(80)}",
        )
    }

    /** Emits cancellation as a typed child outcome, not as a generic failure. */
    fun onSubAgentCancelled(executionId: String, actionId: String, agentId: String, parentId: String? = null) {
        if (!isOpenExecution(executionId) || actionId.isBlank()) return
        appendTrace(
            executionId = executionId,
            kind = ExecutionTraceKind.TOOL_CANCELLED,
            summary = "Sub-agent cancelled: ${agentId.take(80)}",
            actionId = actionId,
            parentId = parentId,
            machineTag = "subagent_cancelled",
            provenance = "subagent:${agentId.take(80)}",
        )
    }

    /** Publishes a compact, user-safe final verification result for ChatScreen. */
    fun onFinalAnswerVerified(
        verified: Boolean,
        issueCount: Int,
        details: List<String> = emptyList(),
        executionId: String = ""
    ) {
        if (isOpenExecution(executionId)) {
            onVerificationStarted(executionId, "final_answer", "Checking final answer")
            onVerificationCompleted(
                executionId = executionId,
                actionId = "final_answer",
                passed = verified,
                detail = details.joinToString("; ").take(160),
                errorCode = if (verified) null else "final_answer_verification_failed",
            )
        }
        statusUpdate { current ->
            if (!belongsToActiveExecution(current, executionId)) return@statusUpdate current
            current.copy(
                finalAnswerVerification = FinalAnswerUiState(
                    verified = verified,
                    issueCount = issueCount.coerceAtLeast(0),
                    details = details.take(3).map { it.take(160) }
                )
            )
        }
    }

    /** Signal explicit user or lifecycle cancellation of the active graph. */
    fun onGraphCancelled(executionId: String) {
        var traceAccepted = false
        var statusAccepted = false
        synchronized(traceLock) {
            if (isOpenExecution(executionId)) {
                // Keep terminal admission and UI status atomic; the terminal marker
                // must not make the status transition reject itself.
                statusUpdate { current ->
                    if (!acceptsEvent(current.executionId, executionId) ||
                        current.executionStage in TERMINAL_STAGES
                    ) return@statusUpdate current
                    statusAccepted = true
                    current.copy(
                        isWorking = false,
                        executionStage = ExecutionStage.CANCELLED,
                        currentAction = "Cancelled",
                        activeNodeId = "",
                        activeNodeAction = "",
                        cancellationRequested = false,
                        waitingForApproval = false,
                        approvalInterruptId = "",
                    )
                }
                terminalExecutions += executionId
                traceAccepted = true
            }
        }
        if (traceAccepted || statusAccepted) {
            appendTrace(executionId, ExecutionTraceKind.CANCELLED, "Execution cancelled", machineTag = "execution_cancelled", allowTerminal = true)
        }
        safeLog { Log.i(TAG, "EXEC_STATUS_CANCELLED") }
    }

    /** Reset to idle (e.g. on session clear or ViewModel cleared). */
    fun reset() {
        synchronized(traceLock) {
            _status.update { AgentState() }
            traceHistory.clear()
            traceBuffers.clear()
            toolTraceLifecycles.clear()
            toolTraceContexts.clear()
            modelTurnStore.clear()
            responseLifecycle.clear()
            terminalExecutions.clear()
            approvalOwners.clear()
            approvalActionOwners.clear()
        }
        _trace.update { emptyList() }
        LiveStepStore.clear()
        AgentEventBus.clear()
    }

    private fun onToolTerminal(
        executionId: String,
        actionId: String,
        toolName: String,
        kind: ExecutionTraceKind,
        summaryPrefix: String,
        durationMs: Long,
        detail: String?,
        errorCode: String? = null,
    ) {
        synchronized(traceLock) {
            val lifecycle = toolTraceLifecycles[executionId] ?: return
            if (lifecycle.toolName(executionId, actionId) != toolName) {
                safeLog { Log.w(TAG, "TRACE_TOOL_IDENTITY_REJECTED owner=${executionId.take(8)}") }
                return
            }
            // Tool traces are execution-owned. The single visible AgentState may
            // already belong to (or be terminal for) a different execution.
            if (!isOpenExecution(executionId)) {
                safeLog { Log.w(TAG, "TRACE_TOOL_TERMINAL_REJECTED owner=${executionId.take(8)}") }
                return
            }
            val context = toolTraceContexts[executionId]?.get(actionId)
            // Why it failed, for the AIRI Computer: a step refused before it ran has no output of its own.
            if (kind == ExecutionTraceKind.TOOL_FAILED && !detail.isNullOrBlank() &&
                LiveStepStore.get(executionId, actionId)?.output.isNullOrBlank()
            ) {
                LiveStepStore.putOutput(
                    executionId, actionId,
                    PrivacyGuard.redactForStorage(detail, LiveStepStore.MAX_OUTPUT_CHARS),
                )
            }
            if (context != null && traceSnapshot(executionId).none {
                    it.actionId == actionId && it.kind == ExecutionTraceKind.TOOL_OUTPUT
                }) {
                onToolOutput(
                    executionId = executionId,
                    actionId = actionId,
                    toolName = toolName,
                    outputSummary = detail ?: summaryPrefix,
                    parentId = context.parentId,
                )
            }
            if (!lifecycle.admitTerminal(
                    executionId,
                    actionId,
                    toolName,
                    successful = kind == ExecutionTraceKind.TOOL_COMPLETED,
                )) {
                safeLog { Log.w(TAG, "TRACE_TOOL_TERMINAL_REJECTED owner=${executionId.take(8)}") }
                return
            }
            appendTrace(executionId, kind, "$summaryPrefix: $toolName", detail, actionId, durationMs,
                errorCode, machineTag = "tool_call", parentId = context?.parentId,
                inputParams = context?.inputParams.orEmpty(),
                provenance = toolName, toolName = toolName)
        }
    }

    fun recordGovernanceAudit(audit: ExecutionGovernanceAudit, kind: ExecutionTraceKind): Boolean {
        val safe = audit.redacted()
        val executionId = safe.executionId?.takeIf { it.isNotBlank() } ?: return false
        return appendTrace(
            executionId = executionId,
            kind = kind,
            summary = kind.name,
            actionId = safe.actionId,
            governance = safe,
            timestampMs = safe.timestampMs,
            status = when (kind) {
                ExecutionTraceKind.POLICY_DECISION -> if (safe.decision == "ALLOW") ExecutionTraceStatus.COMPLETED else ExecutionTraceStatus.FAILED
                ExecutionTraceKind.APPROVAL_WAITING -> ExecutionTraceStatus.WAITING
                ExecutionTraceKind.APPROVAL_APPROVED -> ExecutionTraceStatus.COMPLETED
                ExecutionTraceKind.APPROVAL_EXECUTED -> if (safe.decision == "EXECUTED") ExecutionTraceStatus.COMPLETED else ExecutionTraceStatus.FAILED
                ExecutionTraceKind.APPROVAL_REJECTED,
                ExecutionTraceKind.APPROVAL_EXPIRED,
                ExecutionTraceKind.APPROVAL_DECISION_UNAVAILABLE -> ExecutionTraceStatus.FAILED
                else -> ExecutionTraceStatus.PENDING
            },
            machineTag = "governance:${safe.type.name.lowercase()}",
        )
    }

    private fun appendTrace(
        executionId: String,
        kind: ExecutionTraceKind,
        summary: String,
        detail: String? = null,
        actionId: String? = null,
        durationMs: Long? = null,
        errorCode: String? = null,
        machineTag: String? = null,
        parentId: String? = null,
        inputParams: Map<String, String> = emptyMap(),
        outputSummary: String? = null,
        provenance: String? = null,
        allowTerminal: Boolean = false,
        governance: ExecutionGovernanceAudit? = null,
        timestampMs: Long = System.currentTimeMillis(),
        status: ExecutionTraceStatus? = null,
        toolName: String? = null,
    ): Boolean {
        val normalizedErrorCode = ExecutionTraceBuffer.normalizeErrorCode(errorCode)
        val event = synchronized(traceLock) {
            val buffer = traceBuffers[executionId] ?: return false
            if (executionId in terminalExecutions && !allowTerminal) return false
            val appended = buffer.append(
                executionId = executionId,
                kind = kind,
                summary = safeTraceSummary(summary, kind),
                detail = if (normalizedErrorCode != null || detail != null) {
                    val omittedLength = detail?.length?.coerceAtLeast(0) ?: 0
                    val typed = normalizedErrorCode?.let { "code=$it; " }.orEmpty()
                    "${typed}Details omitted (${omittedLength} chars)"
                } else null,
                actionId = actionId,
                durationMs = durationMs,
                errorCode = normalizedErrorCode,
                machineTag = machineTag,
                parentId = parentId,
                // Same field-level policy as the persisted trace: control keys only, free text omitted.
                inputParams = com.airi.assistant.ai.agent.trace.TraceContentPolicy.redactParams(inputParams),
                outputSummary = outputSummary?.let { "Output omitted (${it.length.coerceAtLeast(0)} chars)" },
                provenance = provenance?.let { PrivacyGuard.redactForTrace(it, ExecutionTraceBuffer.MAX_TAG_CHARS) },
                toolName = toolName ?: actionId?.let { toolTraceLifecycles[executionId]?.toolName(executionId, it) },
                governance = governance,
                timestampMs = timestampMs,
                status = status ?: kind.defaultStatus(),
            ) ?: run {
                // Never silent: the reason codes carry no user content.
                safeLog { Log.w(TAG, "TRACE_EVENT_REJECTED kind=$kind owner=${executionId.take(8)} reasons=${buffer.rejectionCounts()}") }
                return false
            }
            val currentSnapshot = buffer.snapshot()
            traceHistory[executionId] = currentSnapshot
            while (traceHistory.size > maxTraceHistory) {
                // Never evict the execution that is being written (nor its model turns).
                val evictedKey = traceHistory.keys.firstOrNull { it != executionId } ?: break
                traceHistory.remove(evictedKey)
                modelTurnStore.remove(evictedKey)
            }
            if (_status.value.executionId == executionId) {
                _trace.update { currentSnapshot }
            }
            appended
        }
        if (event.governance == null) ExecutionAuditLog.enqueue(event)
        val phase = responseLifecycle.onTrace(executionId, kind)
        if (phase?.terminal == true && kind.isExecutionTerminal) {
            val path = responseLifecycle.history(executionId).joinToString(">") { it.phase.name }
            safeLog { Log.i(TAG, "RESPONSE_LIFECYCLE execution=${executionId.take(8)} path=$path") }
        }
        AgentEventBus.emit(AgentEvent.fromTrace(event))
        safeLog { Log.d(TAG, "TRACE kind=${event.kind} seq=${event.sequence} execution=${event.executionId.take(8)}") }
        return true
    }

    private fun safeTraceSummary(summary: String, kind: ExecutionTraceKind): String {
        val toolLabel = summary.substringAfter(": ", "").trim()
            .takeIf { it.matches(SAFE_IDENTIFIER) }
        return if (toolLabel != null && kind in setOf(
                ExecutionTraceKind.TOOL_REQUESTED, ExecutionTraceKind.TOOL_VALIDATED,
                ExecutionTraceKind.TOOL_DISPATCHED,
                ExecutionTraceKind.TOOL_STARTED, ExecutionTraceKind.TOOL_OUTPUT,
                ExecutionTraceKind.TOOL_COMPLETED, ExecutionTraceKind.TOOL_FAILED,
                ExecutionTraceKind.TOOL_UNKNOWN, ExecutionTraceKind.TOOL_CANCELLED,
                ExecutionTraceKind.RESULT_RETURNED,
            )) "${kind.name.lowercase().replace('_', ' ')}: $toolLabel"
        else kind.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)
    }

    /** Serialize status transitions with trace ownership updates. */
    private inline fun statusUpdate(crossinline transform: (AgentState) -> AgentState) {
        synchronized(traceLock) { _status.update { sanitizeAgentState(transform(it)) } }
    }

    private fun sanitizeAgentState(state: AgentState): AgentState = state.copy(
        currentAction = state.currentAction.takeIf { it in SAFE_STATUS_LABELS } ?: "Progress updated",
        activeGoalDescription = state.activeGoalDescription
            .takeIf { it.isNotBlank() }
            ?.let { PrivacyGuard.redactForTrace(it, 1_000) }
            ?: "",
        activeNodeAction = state.activeNodeAction
            .takeIf { it.isNotBlank() }
            ?.let { PrivacyGuard.redactForTrace(it, 240) }
            ?: "",
        recoveryReason = state.recoveryReason
            .takeIf { it.isNotBlank() }
            ?.let { PrivacyGuard.redactForTrace(it, 240) }
            ?: "",
        confirmationRequest = state.confirmationRequest?.copy(
            actionDisplayName = "Approval required",
            actionDescription = "Approval details omitted",
        ),
        finalAnswerVerification = state.finalAnswerVerification?.copy(
            details = state.finalAnswerVerification.details.map { "Verification details omitted" },
        ),
    )

    private val SAFE_STATUS_LABELS = setOf(
        "Planning", "Waiting for approval", "Resuming approved action", "Approval cancelled",
        "Approval expired", "Execution failed", "Execution timed out", "Cancelled", "Done", "Stopping…",
    )

    private val SAFE_IDENTIFIER = Regex("[A-Za-z0-9_.:-]{1,80}")
    private val SAFE_MODEL_IDENTIFIER = Regex("[A-Za-z0-9_.:/-]{1,80}")

    private fun safeIdentifier(value: String): String = value.trim().take(80)
        .takeIf { SAFE_IDENTIFIER.matches(it) } ?: "unknown"

    /** Provider/model ids may contain "/" (vendor/model); everything else stays restricted. */
    private fun safeModelIdentifier(value: String): String = value.trim().take(80)
        .takeIf { SAFE_MODEL_IDENTIFIER.matches(it) && !it.contains("..") } ?: "unknown"

    private val RECOVERABLE_FAILURE_KINDS = setOf(
        ExecutionTraceKind.TOOL_FAILED,
        ExecutionTraceKind.TOOL_UNKNOWN,
        ExecutionTraceKind.TOOL_CANCELLED,
    )

    // ── Internal helper ───────────────────────────────────────────────────────

    internal fun acceptsEvent(activeExecutionId: String, eventExecutionId: String): Boolean =
        activeExecutionId.isNotBlank() && eventExecutionId.isNotBlank() &&
            activeExecutionId == eventExecutionId

    internal fun belongsToSession(activeSessionId: String, eventSessionId: String): Boolean =
        activeSessionId.isNotBlank() && eventSessionId.isNotBlank() &&
            activeSessionId == eventSessionId

    private fun belongsToActiveExecution(current: AgentState, executionId: String): Boolean =
        acceptsEvent(current.executionId, executionId) &&
            current.executionStage !in TERMINAL_STAGES &&
            !current.cancellationRequested

    private fun isOpenExecutionLocked(executionId: String): Boolean =
        executionId.isNotBlank() && executionId in traceBuffers && executionId !in terminalExecutions

    private fun isOpenExecution(executionId: String): Boolean = synchronized(traceLock) {
        executionId.isNotBlank() && executionId in traceBuffers && executionId !in terminalExecutions
    }

    private data class ToolTraceContext(
        val toolName: String,
        val inputParams: Map<String, String>,
        val parentId: String?,
    )

    private val TERMINAL_STAGES = setOf(
        ExecutionStage.COMPLETED,
        ExecutionStage.FAILED,
        ExecutionStage.CANCELLED,
    )

    /** Observability must never break execution, including local JVM tests. */
    private inline fun safeLog(block: () -> Int) {
        runCatching { block() }
    }
}
