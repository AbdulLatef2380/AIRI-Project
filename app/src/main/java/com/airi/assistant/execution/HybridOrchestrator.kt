package com.airi.assistant.execution

import android.content.Context
import android.util.Log
import com.airi.assistant.core.debug.EventSeverity
import com.airi.assistant.core.debug.RuntimeEventLog
import com.airi.assistant.execution.backend.RuntimeBackend
import com.airi.assistant.execution.diagnostics.ExecTransitionEvent
import com.airi.assistant.execution.diagnostics.ExecutionDiagnosticsState
import com.airi.assistant.execution.privacy.PrivacyGuard
import com.airi.assistant.execution.privacy.SanitizationResult
import com.airi.assistant.execution.prefs.ExecModePreferences
import com.airi.assistant.execution.router.RuntimeRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Top-level entry point for the Hybrid Execution layer — production-hardened.
 *
 * ## Execution ownership (ONE active owner at a time)
 * A [Mutex] serializes [executeStream] calls. If a new request arrives while
 * one is running, the previous call's coroutine must already have been
 * cancelled at the call site ([ChatViewModel]) before [executeStream] is
 * re-entered. The Mutex ensures the new call waits for all cleanup of the
 * previous call to complete before acquiring ownership.
 *
 * ## Stale-stream guard (generation counter)
 * Each [executeStream] call atomically increments [currentGenId].
 * Token callbacks check `genId == currentGenId` before dispatching to UI.
 * If a slow cancel allows two concurrent calls (which should not happen
 * given the Mutex), the stale call's tokens are silently dropped.
 *
 * ## Cancellation
 * [cancel] sets [cancelled] and is safe to call from any thread/dispatcher.
 * The Mutex is NOT held by [cancel] — cancellation must be non-blocking.
 * Structural cancellation (coroutine scope cancel) is the primary mechanism;
 * [cancelled] is a belt-and-suspenders safety net.
 *
 * ## Privacy gate
 * Cloud-bound requests pass through [PrivacyGuard] before reaching the
 * adapter. MAXIMUM privacy routes to local; BALANCED sanitizes the prompt.
 *
 * ## Failover
 * Primary backend failure triggers sequential fallback through
 * [RuntimeRouter.RoutingDecision.fallbacks]. Each failover is logged to
 * [RuntimeEventLog] and recorded in [execDiagnostics].
 *
 * ## Observability
 * [execDiagnostics] is a [StateFlow] of [ExecutionDiagnosticsState] updated
 * at every significant lifecycle event (start, token, complete, error, cancel,
 * fallback, retry).
 */
class HybridOrchestrator(
    private val router: RuntimeRouter,
    private val prefs:  ExecModePreferences,
    /** Read on every request, so accepting or withdrawing the notice applies at once. */
    private val cloudTermsAccepted: () -> Boolean,
) : AgentOrchestrator {

    // ── Execution ownership ───────────────────────────────────────────────────

    /**
     * Lock that serializes [executeStream] calls (a Mutex with a bounded wait; item 29).
     * ONE active execution owner at a time — no concurrent streams.
     */
    private val executionLock = BoundedExecutionLock()

    /** Owns the active generation and rejects stale or cancelled callbacks. */
    private val generationGate = ExecutionGenerationGate()

    // ── Observability ─────────────────────────────────────────────────────────

    private val _execDiagnostics = MutableStateFlow(ExecutionDiagnosticsState())
    val execDiagnostics: StateFlow<ExecutionDiagnosticsState> = _execDiagnostics.asStateFlow()

    // ── Session counters (cumulative) ─────────────────────────────────────────
    private var sessionRetryCount        = 0
    private var sessionFallbackCount     = 0
    private var sessionCancellationCount = 0
    private val transitionHistory        = ArrayDeque<ExecTransitionEvent>(MAX_HISTORY)

    // ── Cancellation API ──────────────────────────────────────────────────────

    /**
     * Signal cancellation of any in-flight execution.
     * Thread-safe. Does NOT acquire [executionLock].
     */
    /** Tracks the currently executing backend so cancel() can reach its native cancel path. */
    @Volatile private var activeBackend_: RuntimeBackend? = null
    /** Last successful backend identity; valid until the next completed generation. */
    @Volatile var lastExecutionSource: String = "Unresolved"
        private set

    /**
     * Signal cancellation. Propagates to the active backend's own cancellation
     * mechanism — for LocalLlamaBackend this reaches LlamaNative.nativeCancel()
     * within one llama_decode chunk, preventing unbounded JNI blocking.
     */
    fun cancel() {
        generationGate.cancel()
        val backend = activeBackend_
        if (backend != null) {
            Log.i(TAG, "cancel() → ${backend.id} genId=${generationGate.currentGenerationId()}")
            runCatching { backend.cancelStream() }
                .onFailure { e -> Log.w(TAG, "cancelStream threw: ${e.message}") }
        } else {
            Log.i(TAG, "cancel() — no active backend genId=${generationGate.currentGenerationId()}")
        }
        RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.WARN, "Cancel requested")
        updateDiagnostics { copy(isStreaming = false, lastCancelReason = "User cancel") }
    }

    /** Clear cancel flag before starting a new generation. */
    fun resetCancel() = generationGate.resetCancel()

    // ── Primary API ───────────────────────────────────────────────────────────

    /**
     * Execute a request end-to-end: route → privacy gate → primary backend
     * → automatic fallback → origin-tagging.
     *
     * [executeStream] is serialized by [executionLock]. Concurrent calls
     * queue and execute sequentially (the previous must be cancelled first
     * by the call site for normal interactive chat).
     *
     * @param request     Fully-formed execution request.
     * @param context     Android Context for device signals.
     * @param onToken     Per-token callback (may fire from IO thread).
     * @param onComplete  Called exactly once on success: (fullText, latencyMs, origin, metadata).
     * @param onError     Called exactly once when ALL backends fail: (message, origin).
     */
    override suspend fun executeStream(
        request:    ExecutionRequest,
        context:    Context,
        onToken:    suspend (String) -> Unit,
        onComplete: suspend (String, Long, ExecOrigin, CompletionMetadata) -> Unit,
        onError:    suspend (String, ExecOrigin)       -> Unit
    ) = executeStreamWithFailure(
        request = request,
        context = context,
        onToken = onToken,
        onComplete = onComplete,
        onFailure = { failure, origin ->
            onError(failure.safeMessage ?: failure.code ?: "Execution failed", origin)
        },
    )

    override suspend fun executeStreamWithFailure(
        request: ExecutionRequest,
        context: Context,
        onToken: suspend (String) -> Unit,
        onComplete: suspend (String, Long, ExecOrigin, CompletionMetadata) -> Unit,
        onFailure: suspend (ExecutionFailure, ExecOrigin) -> Unit,
    ) = executionLock.withLock<Unit>(
        waitLimitMs = BoundedExecutionLock.DEFAULT_WAIT_LIMIT_MS,
        onWaited = { waitedMs, acquired ->
            Log.w(TAG, "EXEC_LOCK_WAIT waitedMs=$waitedMs acquired=$acquired")
            RuntimeEventLog.post("ORCHESTRATOR",
                if (acquired) EventSeverity.WARN else EventSeverity.ERROR,
                "Execution lock waited ${waitedMs}ms acquired=$acquired")
        },
        onBusy = {
            onFailure(
                ExecutionFailure(
                    type = ExecutionFailure.Type.UNKNOWN,
                    stage = ExecutionFailure.Stage.PREPARATION,
                    code = "execution_lock_busy",
                    recoveryAction = ExecutionFailure.RecoveryAction.START_NEW_REQUEST,
                ),
                ExecOrigin.NONE,
            )
        },
    ) {
        val genId = generationGate.beginGeneration()
        val terminalGuard = TerminalDeliveryGuard()
        val ownedRequest = request.withResolvedIdentity()
        val lifecycle = ExecutionStateMachine()
        lifecycle.transition(ExecutionLifecycleState.PREPARING)
        fun move(next: ExecutionLifecycleState) {
            if (lifecycle.transition(next) || lifecycle.state == next) {
                updateDiagnostics {
                    copy(
                        lifecycleState = lifecycle.state,
                        activeExecutionId = ownedRequest.identity?.executionId.orEmpty()
                    )
                }
            }
        }
        suspend fun cancelAndThrow(stage: String): Nothing {
            move(ExecutionLifecycleState.CANCELLED)
            if (terminalGuard.tryDeliver()) onFailure(
                ExecutionFailure(
                    type = ExecutionFailure.Type.CANCELLED,
                    stage = ExecutionFailure.Stage.AGENT_LOOP,
                    code = "request_cancelled",
                ),
                ExecOrigin.NONE,
            )
            throw generationCancelled(stage)
        }

        RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.INFO,
            "gen#$genId request=${ownedRequest.identity?.requestId} " +
            "execution=${ownedRequest.identity?.executionId} " +
            "EXECUTE ${ownedRequest.queryType.name} mode=${prefs.effectiveMode.name} " +
            "model=${ownedRequest.requestedModelId.ifBlank { "unspecified" }} " +
            "tokens_est=${ownedRequest.estimatedPromptTokens}")

        updateDiagnostics {
            copy(
                isStreaming = true,
                activeBackend = "routing",
                activeExecutionId = ownedRequest.identity?.executionId.orEmpty(),
                lifecycleState = lifecycle.state
            )
        }
        move(ExecutionLifecycleState.VALIDATING)

        // ── Step 1: Route ──────────────────────────────────────────────────
        val decision = router.route(ownedRequest, context)
        // Tell the person when the cloud model could not be used because the device is offline,
        // so the answer that follows is known to come from the on-device model.
        if (decision.reason == com.airi.assistant.execution.router.RoutingPolicy.DecisionReason.NETWORK_UNAVAILABLE ||
            decision.reason == com.airi.assistant.execution.router.RoutingPolicy.DecisionReason.CLOUD_ONLY_OFFLINE_FALLBACK
        ) {
            com.airi.assistant.core.ExecutionTraceGateway.emit(
                com.airi.assistant.ui.activity.ActivityEvent(
                    message = "Offline: answering with the on-device model",
                    detail = "The cloud model needs a connection.",
                    category = com.airi.assistant.ui.activity.ActivityCategory.ROUTING,
                    severity = com.airi.assistant.ui.activity.ActivitySeverity.INFO,
                )
            )
        }

        if (generationGate.isCancelled()) {
            cancelAndThrow("after routing")
        }

        // ── Step 2: Evaluate one sanitized cloud copy for every cloud attempt ──
        // The primary backend can be local while a cloud backend appears later as a
        // fallback. Prepare the cloud copy once, then skip blocked cloud attempts
        // without preventing a local primary from running.
        val termsMissing = decision.allBackends.any { it.origin.isCloudBound() } && !cloudTermsAccepted()
        val cloudRequest = if (termsMissing) {
            null
        } else if (decision.allBackends.any { it.origin.isCloudBound() }) {
            applyPrivacyGate(genId, ownedRequest)
        } else {
            ownedRequest
        }
        move(ExecutionLifecycleState.PREPARING_CONTEXT)

        // ── Step 3: Execute primary → fallbacks ───────────────────────────
        val allBackends = decision.allBackends
        if (!decision.signals.networkAvailable &&
            decision.primary.origin == ExecOrigin.CLOUD &&
            decision.fallbacks.none { it.origin == ExecOrigin.LOCAL && it.isAvailable }
        ) {
            val failure = ExecutionFailure(
                type = ExecutionFailure.Type.NETWORK_UNAVAILABLE,
                stage = ExecutionFailure.Stage.PREPARATION,
                code = "network_unavailable_no_local_fallback",
                retryable = true,
                recoveryAction = ExecutionFailure.RecoveryAction.RETRY_AFTER_DELAY,
            )
            move(ExecutionLifecycleState.FAILED)
            updateDiagnostics { copy(isStreaming = false, lastErrorMessage = failure.code.orEmpty()) }
            if (terminalGuard.tryDeliver()) onFailure(failure, ExecOrigin.NONE)
            return@withLock
        }
        var lastError   = "No eligible execution backend is available."
        var lastFailure = ExecutionFailure(
            type = ExecutionFailure.Type.UNKNOWN,
            stage = ExecutionFailure.Stage.PREPARATION,
            code = "no_eligible_backend",
            recoveryAction = ExecutionFailure.RecoveryAction.START_NEW_REQUEST,
        )
        var lastOrigin  = decision.primary.origin
        if (termsMissing) {
            lastError = "Accept the cloud terms to use a cloud model."
            lastFailure = ExecutionFailure(
                type = ExecutionFailure.Type.UNKNOWN,
                stage = ExecutionFailure.Stage.PREPARATION,
                code = "cloud_terms_not_accepted",
                recoveryAction = ExecutionFailure.RecoveryAction.START_NEW_REQUEST,
                safeMessage = lastError,
            )
        }
        move(ExecutionLifecycleState.EXECUTING)

        for ((idx, backend) in allBackends.withIndex()) {
            if (generationGate.isCancelled()) {
                cancelAndThrow("during execution on ${backend.id}")
            }

            if (!backend.isAvailable) {
                RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.WARN,
                    "gen#$genId Skipping ${backend.id} — unavailable")
                continue
            }

            if (backend.origin.isCloudBound() && cloudRequest == null) {
                RuntimeEventLog.post(
                    "ORCHESTRATOR",
                    EventSeverity.WARN,
                    "gen#$genId Skipping ${backend.id} — privacy blocks cloud dispatch"
                )
                continue
            }

            val isFallback = idx > 0
            val req = if (backend.origin.isCloudBound()) cloudRequest!! else ownedRequest
            // A local fallback is a new execution target. Reusing a cloud
            // requestedModelId makes LocalLlamaBackend reject the request
            // because model IDs belong to different namespaces.
            val targetRequest = if (backend.origin.isCloudBound()) req else backend.rebindForExecution(req)

            if (isFallback) {
                sessionFallbackCount++
                val prevId = allBackends[idx - 1].id
                recordTransition(prevId, backend.id, lastError, backend.origin, ownedRequest.identity!!.executionId)
                RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.WARN,
                    "gen#$genId FALLBACK ${allBackends[idx-1].id} → ${backend.id} reason=${lastError.take(60)}")
                updateDiagnostics { copy(
                    fallbackCount     = sessionFallbackCount,
                    lastFallbackFrom  = allBackends[idx - 1].id,
                    lastFallbackTo    = backend.id,
                    lastFallbackReason = lastError.take(80)
                )}
                // B-07: Post a user-visible activity event so ChatScreen can show a
                // non-intrusive notice that cloud failed and local model is being used.
                if (allBackends[idx - 1].origin == com.airi.assistant.execution.ExecOrigin.CLOUD
                    && backend.origin == com.airi.assistant.execution.ExecOrigin.LOCAL) {
                    com.airi.assistant.core.ExecutionTraceGateway.emit(
                        com.airi.assistant.ui.activity.ActivityEvent(
                            message  = "Cloud model unavailable — using local model",
                            detail   = lastError.take(80),
                            category = com.airi.assistant.ui.activity.ActivityCategory.ROUTING,
                            severity = com.airi.assistant.ui.activity.ActivitySeverity.WARN
                        )
                    )
                }
            }

            updateDiagnostics { copy(
                activeBackend  = backend.id,
                activeProvider = null,
                activeOrigin   = backend.origin
            )}

            RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.INFO,
                "gen#$genId → ${backend.id} (attempt ${idx + 1}/${allBackends.size})")

            var backendSucceeded = false
            var completionDelivered = false
            val attemptGuard = BackendCallbackGuard(
                generationGate = generationGate,
                generationId = genId,
                cancellationToken = targetRequest.cancellationToken,
            )
            val streamStart      = System.currentTimeMillis()
            // Retain the emitted prefix to prohibit backend failover after any
            // user-visible output; otherwise two models could be mixed in one reply.
            val attemptBuffer = StringBuilder()

            activeBackend_ = backend
            if (idx == 0) lastExecutionSource = "${backend.displayName} (pending)"
            try {
                backend.generateStreamWithFailure(
                request    = targetRequest,
                onToken    = { token ->
                    if (token.isNotEmpty() && !terminalGuard.wasDelivered()) {
                        attemptGuard.deliverToken {
                            if (!completionDelivered && !terminalGuard.wasDelivered()) {
                                attemptBuffer.append(token)
                                onToken(token)
                            }
                        }
                    }
                },
                onComplete = { fullText, latencyMs, completionMetadata ->
                    targetRequest.cancellationToken.throwIfCancelled()
                    if (!attemptGuard.tryStartTerminal()) return@generateStreamWithFailure
                    val streamedText = attemptBuffer.toString()
                    val reconciliation = reconcileStreamCompletion(streamedText, fullText)
                    val committedText = reconciliation.finalText
                    if (!reconciliation.isCompatible) {
                        lastError = "Backend final response did not match streamed output."
                        lastOrigin = backend.origin
                        lastFailure = ExecutionFailure(
                            type = ExecutionFailure.Type.RESPONSE_FAILED,
                            stage = ExecutionFailure.Stage.RESPONSE,
                            code = "final_text_mismatch",
                            providerId = targetRequest.resolvedProviderId.ifBlank { targetRequest.requestedProviderId }.ifBlank { null },
                            modelId = targetRequest.resolvedModelId.ifBlank { targetRequest.requestedModelId }.ifBlank { null },
                            partialOutputExists = streamedText.isNotBlank(),
                            recoveryAction = ExecutionFailure.RecoveryAction.START_NEW_REQUEST,
                        )
                    } else if (attemptGuard.isCurrent() && !completionDelivered && committedText.isNotBlank() && terminalGuard.tryDeliver()) {
                        completionDelivered = true
                        backendSucceeded = true
                        lastExecutionSource = backend.sourceLabel
                        move(ExecutionLifecycleState.STREAMING)
                        updateDiagnostics { copy(
                            isStreaming          = false,
                            lastStreamDurationMs = System.currentTimeMillis() - streamStart,
                            lastProviderLatencyMs = latencyMs
                        )}
                        RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.INFO,
                            "gen#$genId ${backend.id} OK latency=${latencyMs}ms")
                        if (reconciliation.undeliveredTail.isNotEmpty() && attemptGuard.isCurrent()) {
                            onToken(reconciliation.undeliveredTail)
                        }
                        move(ExecutionLifecycleState.COMPLETED)
                        val resolvedMetadata = completionMetadata.copy(
                            requestedModelId = completionMetadata.requestedModelId.ifBlank { ownedRequest.requestedModelId },
                            requestedProviderId = completionMetadata.requestedProviderId.ifBlank { ownedRequest.requestedProviderId },
                            resolvedModelId = completionMetadata.resolvedModelId.ifBlank { targetRequest.resolvedModelId },
                            resolvedProviderId = completionMetadata.resolvedProviderId.ifBlank { targetRequest.resolvedProviderId },
                            fallbackReason = completionMetadata.fallbackReason
                                ?: lastError.takeIf { isFallback }?.take(160),
                        )
                        onComplete(committedText, latencyMs, backend.origin, resolvedMetadata)
                    }
                },
                onFailure = { failure ->
                    if (!attemptGuard.tryStartTerminal()) return@generateStreamWithFailure
                    lastFailure = failure.copy(
                        partialOutputExists = failure.partialOutputExists || attemptBuffer.isNotEmpty(),
                        providerId = failure.providerId ?: targetRequest.resolvedProviderId
                            .ifBlank { targetRequest.requestedProviderId }.ifBlank { null },
                        modelId = failure.modelId ?: targetRequest.resolvedModelId
                            .ifBlank { targetRequest.requestedModelId }.ifBlank { null },
                    )
                    lastError  = failure.safeMessage ?: failure.code ?: failure.type.name
                    lastOrigin = backend.origin
                    RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.WARN,
                        "gen#$genId ${backend.id} failed type=${failure.type} code=${failure.code}")
                    updateDiagnostics { copy(lastErrorMessage = lastError.take(100)) }
                }
                )
            } catch (e: TimeoutCancellationException) {
                activeBackend_ = null
                runCatching { backend.cancelStream() }
                    .onFailure { cancelError -> Log.w(TAG, "timeout cancelStream failed for ${backend.id}: ${cancelError.message}") }
                move(ExecutionLifecycleState.FAILED)
                updateDiagnostics { copy(isStreaming = false, lastErrorMessage = "Execution timed out") }
                throw e
            } catch (_: CancellationException) {
                activeBackend_ = null
                cancelAndThrow("backend ${backend.id} coroutine cancellation")
            }

            if (generationGate.isCancelled()) {
                activeBackend_ = null
                cancelAndThrow("after backend ${backend.id}")
            }
            if (backendSucceeded) {
                activeBackend_ = null
                return@withLock
            }
            activeBackend_ = null
            if (attemptBuffer.isNotEmpty() ||
                ownedRequest.externalOperationInFlight ||
                !ownedRequest.allowBackendFallback
            ) break
        }

        // All backends exhausted.
        if (generationGate.isCancelled()) cancelAndThrow("after backend attempts")
        activeBackend_ = null
        move(ExecutionLifecycleState.FAILED)
        updateDiagnostics { copy(isStreaming = false, lastErrorMessage = lastError) }
        RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.ERROR,
            "gen#$genId All backends failed. Last: ${lastError.take(80)}")
        if (terminalGuard.tryDeliver()) onFailure(
            lastFailure.copy(partialOutputExists = lastFailure.partialOutputExists || lastFailure.type == ExecutionFailure.Type.RESPONSE_FAILED),
            lastOrigin,
        )
    }

    // ── Privacy gate ──────────────────────────────────────────────────────────

    /**
     * Prepare a sanitized request for all cloud-capable backends in the routing
     * decision. A null result means cloud is blocked; callers may still dispatch
     * local backends in the same decision.
     */
    private fun applyPrivacyGate(
        genId: Long,
        request: ExecutionRequest
    ): ExecutionRequest? = when (val guardResult = PrivacyGuard.evaluate(
            request      = request,
            privacyLevel = prefs.privacyLevel,
            execMode     = prefs.effectiveMode
        )) {
            is SanitizationResult.Blocked -> {
                RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.WARN,
                    "gen#$genId Privacy blocked cloud dispatch (level=${prefs.privacyLevel.name})")
                null   // Caller routes to local fallback
            }
            is SanitizationResult.Allowed -> {
                if (guardResult.wasSanitized) {
                    RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.INFO,
                        "gen#$genId Prompt sanitized: stripped=${guardResult.strippedItems}")
                }
                guardResult.sanitized
            }
        }

    private fun ExecOrigin.isCloudBound(): Boolean = this == ExecOrigin.CLOUD || this == ExecOrigin.HYBRID

    // ── Backend dispatch helper ───────────────────────────────────────────────

    private suspend fun dispatchToBackend(
        genId:      Long,
        backend:    RuntimeBackend,
        request:    ExecutionRequest,
        onToken:    suspend (String) -> Unit,
        onComplete: suspend (String, Long, ExecOrigin, CompletionMetadata) -> Unit,
        onError:    suspend (String, ExecOrigin)       -> Unit
    ) {
        updateDiagnostics { copy(activeBackend = backend.id, activeOrigin = backend.origin) }
        activeBackend_ = backend
        try {
            backend.generateStream(
                request    = request,
                onToken    = { token ->
                    if (generationGate.accepts(genId)) onToken(token)
                },
                onComplete = { fullText, latencyMs, completionMetadata ->
                    if (generationGate.accepts(genId)) {
                        updateDiagnostics { copy(isStreaming = false, lastStreamDurationMs = latencyMs) }
                        onComplete(fullText, latencyMs, backend.origin, completionMetadata)
                    }
                },
                onError    = { error ->
                    if (!generationGate.isCancelled()) {
                        updateDiagnostics { copy(isStreaming = false, lastErrorMessage = error.take(100)) }
                        onError(error, backend.origin)
                    }
                }
            )
            if (generationGate.isCancelled()) throw generationCancelled("during privacy fallback")
        } finally {
            if (activeBackend_ === backend) activeBackend_ = null
        }
    }

    private fun generationCancelled(stage: String): CancellationException {
        sessionCancellationCount++
        activeBackend_ = null
        updateDiagnostics {
            copy(
                isStreaming = false,
                cancellationCount = sessionCancellationCount,
                lastCancelReason = "Cancelled $stage"
            )
        }
        RuntimeEventLog.post("ORCHESTRATOR", EventSeverity.INFO, "Generation cancelled $stage")
        return CancellationException("Generation cancelled $stage")
    }

    // ── Transition history ───────────────────────────────────────────────────


    private fun recordTransition(from: String, to: String, reason: String, origin: ExecOrigin, executionId: String) {
        val event = ExecTransitionEvent(
            timestampMs = System.currentTimeMillis(),
            fromBackend = from,
            toBackend   = to,
            reason      = reason.take(80),
            origin      = origin,
            executionId = executionId,
        )
        if (transitionHistory.size >= MAX_HISTORY) transitionHistory.removeFirst()
        transitionHistory.addLast(event)
        updateDiagnostics { copy(transitionHistory = transitionHistory.toList()) }
    }

    // ── Diagnostics helper ────────────────────────────────────────────────────

    private fun updateDiagnostics(update: ExecutionDiagnosticsState.() -> ExecutionDiagnosticsState) {
        _execDiagnostics.value = _execDiagnostics.value.update()
    }

    companion object {
        private const val TAG         = "AIRI_HybridOrchestrator"
        private const val MAX_HISTORY = 20
    }
}
