package com.airi.assistant.execution.backend

import com.airi.assistant.core.AiriTrace
import android.content.Context
import android.util.Log
import com.airi.assistant.core.debug.EventSeverity
import com.airi.assistant.core.debug.RuntimeEventLog
import com.airi.assistant.execution.CapabilityProfile
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.ExecOrigin
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.ExecutionResult
import com.airi.assistant.execution.ExecutionFailure
import com.airi.assistant.execution.CompletionMetadata
import com.airi.assistant.execution.CompletionReason
import com.airi.assistant.execution.cloud.CloudAdapterFactory
import com.airi.assistant.execution.cloud.CloudAdapterProvider
import com.airi.assistant.execution.cloud.DefaultCloudAdapterProvider
import com.airi.assistant.execution.cloud.CloudHttpTransport
import com.airi.assistant.execution.cloud.DefaultCloudHttpTransport
import com.airi.assistant.execution.cloud.CloudRequestBudget
import com.airi.assistant.execution.cloud.CloudContinuationPolicy
import com.airi.assistant.execution.cloud.CloudErrorType
import com.airi.assistant.execution.cloud.CloudProviderAdapter
import com.airi.assistant.execution.cloud.ProviderCircuitBreaker
import com.airi.assistant.execution.cloud.ProviderRateLimiter
import com.airi.assistant.execution.cloud.RetryPolicy
import com.airi.assistant.execution.cloud.StructuredOutputJson
import com.airi.assistant.execution.cloud.StructuredOutputTransport
import com.airi.assistant.execution.network.AndroidConnectivityGate
import com.airi.assistant.execution.network.ConnectivityGate
import com.airi.assistant.execution.network.NetworkGuard
import com.airi.assistant.execution.prefs.ExecModePreferences
import com.airi.assistant.telemetry.PrivacyTelemetryReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * Cloud runtime backend.
 *
 * ──  hardening (M1) ─────────────────────────────────────────────────
 * Previous behavior: token-usage was reported via
 *   `runCatching { runBlocking { tokenAccountant?.recordSuccess(...) } }`
 * This blocked the IO dispatcher thread, defeating structured concurrency and
 * risking dispatcher starvation under retry storms. It also swallowed failures
 * silently.
 *
 * New behavior: [tokenAccountant.recordSuccess] is now invoked from the same
 * suspending coroutine that owns the streaming call. No `runBlocking`, no
 * thread-pinning, identical observable behavior to callers.
 *
 * ── Multi-cloud provider failover ────────────────────────────────────
 * When the preferred provider exhausts all [MAX_RETRIES] attempts, [generateStream]
 * automatically falls through to alternate available cloud providers in priority
 * order ([FAILOVER_PRIORITY]) before returning a terminal error. Each fallover is
 * logged to [RuntimeEventLog] so the diagnostics timeline shows the full failure
 * chain. The caller ([HybridOrchestrator]) already handles LOCAL fallback after
 * cloud backend failure — multi-cloud failover happens WITHIN the cloud backend,
 * transparent to the orchestrator.
 */
class CloudBackend(
    private val prefs: ExecModePreferences,
    private val context: Context,
    private val tokenAccountant: com.airi.assistant.execution.accounting.TokenAccountant? = null,
    private val telemetry: PrivacyTelemetryReporter? = null,
    private val adapterProvider: CloudAdapterProvider = DefaultCloudAdapterProvider,
    private val transport: CloudHttpTransport = DefaultCloudHttpTransport,
    private val circuitBreaker: ProviderCircuitBreaker = ProviderCircuitBreaker.shared,
    private val connectivity: ConnectivityGate = AndroidConnectivityGate(context),
) : RuntimeBackend {

    override val id: String = "cloud"
    override val displayName: String = "Cloud"
    override val capabilities: CapabilityProfile = CapabilityProfile.CLOUD_STREAMING
    override val origin: ExecOrigin = ExecOrigin.CLOUD
    @Volatile private var successfulProviderLabel: String = "Cloud provider (unresolved)"
    override val sourceLabel: String get() = successfulProviderLabel

    private fun canFitRequest(request: ExecutionRequest): Boolean {
        val budgetRequest = if (request.requestedProviderId.isBlank()) {
            request.copy(requestedProviderId = (prefs.preferredProvider
                .takeUnless { it == CloudProvider.BRAVE } ?: CloudProvider.GEMINI).name.lowercase())
        } else request
        return CloudRequestBudget.canFit(budgetRequest, capabilities)
    }

    
    private val _requestCount  = java.util.concurrent.atomic.AtomicInteger(0)
    private val _errorCount    = java.util.concurrent.atomic.AtomicInteger(0)
    private val _totalLatencyMs = java.util.concurrent.atomic.AtomicLong(0)
    private val cancelRequested = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var activeRequestJob: Job? = null

    override fun cancelStream() {
        cancelRequested.set(true)
        activeRequestJob?.cancel(kotlinx.coroutines.CancellationException("Cloud request cancelled"))
        RuntimeEventLog.post("CLOUD_BACKEND", EventSeverity.INFO, "Cloud cancellation requested")
    }

    data class NetworkStats(
        val requestCount: Int,
        val errorCount:   Int,
        val avgLatencyMs: Long
    )

    fun stats(): NetworkStats = NetworkStats(
        requestCount = _requestCount.get(),
        errorCount   = _errorCount.get(),
        avgLatencyMs = if (_requestCount.get() > 0) _totalLatencyMs.get() / _requestCount.get() else 0L
    )

    override val isAvailable: Boolean
        get() {
            val guard = NetworkGuard.evaluate(prefs)
            if (guard is NetworkGuard.Decision.Block) return false
            // Availability is a capability of the failover chain, not only of
            // the preferred provider. Previously a missing Gemini key made the
            // whole cloud backend unavailable even when OpenAI/OpenRouter had a
            // valid key, so RuntimeRouter never got a chance to fail over.
            val providers = buildList {
                add(prefs.preferredProvider.takeUnless { it == CloudProvider.BRAVE }
                    ?: CloudProvider.GEMINI)
                FAILOVER_PRIORITY.forEach { if (it !in this) add(it) }
            }
            // A provider whose circuit is open is not available: reporting it so lets the router
            // fall back (to another cloud provider or the local model) without a doomed request.
            return providers.any {
                circuitBreaker.canAttempt(it) &&
                    adapterProvider.create(it, context, request = null, transport = transport).isAvailable
            }
        }

    override suspend fun generateStream(
        request: ExecutionRequest,
        onToken: suspend (String) -> Unit,
        onComplete: suspend (String, Long, CompletionMetadata) -> Unit,
        onError: suspend (String) -> Unit
    ) = generateStreamWithFailure(
        request = request,
        onToken = onToken,
        onComplete = onComplete,
        onFailure = { failure -> onError(failure.safeMessage ?: failure.code ?: "Cloud request failed") },
    )

    override suspend fun generateStreamWithFailure(
        request: ExecutionRequest,
        onToken: suspend (String) -> Unit,
        onComplete: suspend (String, Long, CompletionMetadata) -> Unit,
        onFailure: suspend (ExecutionFailure) -> Unit,
    ) {
        // Metadata only: release builds strip Log.i/d, and a cancelled stream reports nothing.
        AiriTrace.span("cloud_request", null) {
            dispatchCloudStream(request, onToken, onComplete) { failure ->
                AiriTrace.line(
                    "cloud_request failure type=${failure.type.name} stage=${failure.stage.name} " +
                        "code=${AiriTrace.token(failure.code)} provider=${AiriTrace.token(failure.providerId)}",
                    Log.WARN,
                )
                onFailure(failure)
            }
        }
    }

    private suspend fun dispatchCloudStream(
        request: ExecutionRequest,
        onToken: suspend (String) -> Unit,
        onComplete: suspend (String, Long, CompletionMetadata) -> Unit,
        onFailure: suspend (ExecutionFailure) -> Unit,
    ) {
        request.cancellationToken.throwIfCancelled()
        cancelRequested.set(false)
        activeRequestJob = currentCoroutineContext()[Job]
        try {
        request.sendableContentError()?.let { error ->
            onFailure(ExecutionFailure(
                type = ExecutionFailure.Type.UNKNOWN,
                stage = ExecutionFailure.Stage.PREPARATION,
                code = "invalid_request_content",
                recoveryAction = ExecutionFailure.RecoveryAction.REVIEW_REQUEST,
            ))
            return
        }
        if (!canFitRequest(request)) {
            onFailure(ExecutionFailure(
                type = ExecutionFailure.Type.PROVIDER_CONTEXT_LIMIT,
                stage = ExecutionFailure.Stage.PREPARATION,
                code = "context_budget_exceeded_before_dispatch",
                recoveryAction = ExecutionFailure.RecoveryAction.REDUCE_CONTEXT,
            ))
            return
        }
        StructuredOutputJson.validationError(request)?.let { error ->
            onFailure(ExecutionFailure(
                type = ExecutionFailure.Type.PROVIDER_REJECTED,
                stage = ExecutionFailure.Stage.PREPARATION,
                code = "invalid_structured_output_contract",
                recoveryAction = ExecutionFailure.RecoveryAction.REVIEW_REQUEST,
            ))
            return
        }
        when (val guard = NetworkGuard.evaluate(prefs)) {
            is NetworkGuard.Decision.Block -> {
                onFailure(ExecutionFailure(
                    type = ExecutionFailure.Type.NETWORK_UNAVAILABLE,
                    stage = ExecutionFailure.Stage.PREPARATION,
                    code = "network_policy_blocked",
                    recoveryAction = ExecutionFailure.RecoveryAction.CHANGE_PROVIDER,
                ))
                return
            }
            NetworkGuard.Decision.Allow -> {}
        }

        // ── Resolve the provider target for this request ─────────────────────
        // An explicit provider identity is authoritative. Never retry the same
        // model against another provider: provider/model namespaces are not
        // interchangeable, and doing so hides ownership errors from the user.
        val requestedProvider = request.requestedProviderId
            .takeIf { it.isNotBlank() }
            ?.let { id ->
                when {
                    id.equals("groq", ignoreCase = true) -> CloudProvider.CUSTOM
                    else -> CloudProvider.entries.firstOrNull { it.name.equals(id, ignoreCase = true) }
                }
            }
        if (request.requestedProviderId.isNotBlank() &&
            (requestedProvider == null || requestedProvider == CloudProvider.BRAVE)
        ) {
            onFailure(ExecutionFailure(
                type = ExecutionFailure.Type.PROVIDER_REJECTED,
                stage = ExecutionFailure.Stage.PREPARATION,
                code = "unsupported_requested_provider",
                providerId = request.requestedProviderId.takeIf { it.isNotBlank() },
                recoveryAction = ExecutionFailure.RecoveryAction.SELECT_MODEL,
            ))
            return
        }
        val primary = requestedProvider
            ?: prefs.preferredProvider.takeUnless { it == CloudProvider.BRAVE }
            ?: CloudProvider.GEMINI
        val providerQueue = if (requestedProvider != null) {
            listOf(primary)
        } else {
            buildList {
                add(primary)
                FAILOVER_PRIORITY.forEach { if (it !in this) add(it) }
            }
        }

        var lastError = UNKNOWN_CLOUD_ERROR
        var lastFailure = ExecutionFailure(
            type = ExecutionFailure.Type.PROVIDER_UNAVAILABLE,
            stage = ExecutionFailure.Stage.PROVIDER,
            code = "all_cloud_providers_unavailable",
            retryable = true,
            recoveryAction = ExecutionFailure.RecoveryAction.CHANGE_PROVIDER,
        )

        // Audit 4.4: with no network, wait briefly for it to return instead of failing every provider
        // in the chain (and tripping their circuits) for a problem that is the device's, not theirs.
        if (!awaitNetworkOrReport(request, onFailure)) return

        val requestStart = System.currentTimeMillis()
        _requestCount.incrementAndGet(); _globalRequestCount.incrementAndGet()

        for ((attemptIdx, provider) in providerQueue.withIndex()) {
            if (cancelRequested.get()) {
                onFailure(ExecutionFailure(
                    type = ExecutionFailure.Type.CANCELLED,
                    stage = ExecutionFailure.Stage.PROVIDER,
                    code = "request_cancelled",
                ))
                return
            }
            val isFallback = attemptIdx > 0
            if (isFallback) {
                telemetry?.report(com.airi.assistant.telemetry.AgentTelemetryEvent.RuntimeStateChanged(
                    area = "cloud_failover",
                    state = "started",
                    reasonTag = "transient_failure"
                ))
                RuntimeEventLog.post("CLOUD_BACKEND", EventSeverity.WARN,
                    "CLOUD_FAILOVER ${providerQueue[attemptIdx - 1].displayName} → ${provider.displayName}")
                Log.w(TAG, "AIRI CLOUD_FAILOVER from=${providerQueue[attemptIdx-1].name} to=${provider.name}")
            }

            // Structured-output admission is model/capability based and happens
            // before this backend. Do not reject by provider name here: OpenRouter
            // and custom adapters may expose the same native JSON contract, while
            // models without native support must be allowed to use the canonical
            // JSON/fence fallback path. Provider protocol errors remain fail-closed
            // through validation and the adapter's safe error mapping.

            if (!circuitBreaker.tryAcquire(provider)) {
                val waitSeconds = (circuitBreaker.remainingCooldownMs(provider) + 999L) / 1000L
                val paused = "${provider.displayName} is temporarily paused after repeated failures" +
                    if (waitSeconds > 0) " (retry in about ${waitSeconds}s)." else "."
                RuntimeEventLog.post("CLOUD_BACKEND", EventSeverity.WARN,
                    "CIRCUIT_OPEN provider=${provider.name.lowercase()} remainingS=$waitSeconds")
                if (requestedProvider != null) {
                    val remaining = circuitBreaker.remainingCooldownMs(provider)
                    onFailure(ExecutionFailure(
                        type = ExecutionFailure.Type.PROVIDER_UNAVAILABLE,
                        stage = ExecutionFailure.Stage.PROVIDER,
                        code = "provider_circuit_open",
                        providerId = provider.name.lowercase(),
                        retryable = true,
                        retryAfterMs = remaining,
                        recoveryAction = ExecutionFailure.RecoveryAction.RETRY_AFTER_DELAY,
                    ))
                    return
                }
                if (lastError == UNKNOWN_CLOUD_ERROR) lastError = paused
                continue
            }
            // From here every exit must settle the breaker: success/failure below, or release().
            val resolvedModel = CloudAdapterFactory.resolveRequestedModel(provider, request)
                ?: request.resolvedModelId.takeIf { it.isNotBlank() }
            if (provider == CloudProvider.OPENROUTER) {
                val liveModels = com.airi.assistant.execution.cloud.OpenRouterModelRegistry.refresh()
                if (resolvedModel != null && liveModels.isNotEmpty() && resolvedModel !in liveModels) {
                    circuitBreaker.release(provider)
                    onFailure(ExecutionFailure(
                        type = ExecutionFailure.Type.PROVIDER_MODEL_UNAVAILABLE,
                        stage = ExecutionFailure.Stage.PROVIDER,
                        code = "model_not_found",
                        providerId = provider.name.lowercase(),
                        modelId = resolvedModel,
                        recoveryAction = ExecutionFailure.RecoveryAction.SELECT_MODEL,
                    ))
                    return
                }
            }
            var targetRequest = request.copy(
                resolvedProviderId = provider.name.lowercase(),
                resolvedModelId = resolvedModel.orEmpty()
            )
            RuntimeEventLog.post(
                "CLOUD_BACKEND", EventSeverity.INFO,
                "EXECUTION_TARGET provider=${provider.name.lowercase()} model=${resolvedModel ?: "adapter-default"}"
            )
            val adapter = adapterProvider.create(provider, context, targetRequest, transport)
            if (!adapter.isAvailable) {
                Log.d(TAG, "Skipping ${provider.name} — no key configured")
                circuitBreaker.release(provider)
                continue
            }

            // Native structured output is a two-sided contract: the selected model's
            // capability was admitted upstream, but the adapter must also be able to
            // serialize that contract on its wire protocol. Never send a request that
            // the adapter cannot represent, and never use provider names as evidence.
            val nativeStructuredRequested = targetRequest.requiresStructuredOutput ||
                targetRequest.structuredOutput != null
            if (nativeStructuredRequested &&
                adapter.structuredOutputTransport == StructuredOutputTransport.NONE
            ) {
                circuitBreaker.release(provider)
                onFailure(ExecutionFailure(
                    type = ExecutionFailure.Type.PROVIDER_REJECTED,
                    stage = ExecutionFailure.Stage.PREPARATION,
                    code = "structured_output_transport_unsupported",
                    providerId = provider.name.lowercase(),
                    modelId = targetRequest.resolvedModelId.takeIf { it.isNotBlank() },
                    recoveryAction = ExecutionFailure.RecoveryAction.SELECT_MODEL,
                    safeMessage = "The selected adapter cannot send native structured output. Choose a compatible model or use canonical JSON fallback.",
                ))
                return
            }

            RuntimeEventLog.post("CLOUD_BACKEND", EventSeverity.INFO,
                "Streaming via ${provider.displayName} (attempt ${attemptIdx + 1}/${providerQueue.size})")

            var promptTok = 0
            var compTok = 0
            var providerEmittedAnyToken = false

            var thisProviderEmittedAnyToken = false

            suspend fun executeProviderRequest(executionRequest: ExecutionRequest): CloudProviderAdapter.AdapterResult {
                val requestMaxAttempts = RetryPolicy.maxAttemptsForPrompt(
                    estimatedPromptTokens = executionRequest.estimatedPromptTokens,
                    configuredMaxAttempts = MAX_RETRIES,
                )
                val result = try {
                    RetryPolicy.withRetry(maxAttempts = requestMaxAttempts) { attempt ->
                        if (cancelRequested.get() || executionRequest.cancellationToken.isCancelled()) {
                            return@withRetry CloudProviderAdapter.AdapterResult.Failure(
                                error = "Cancelled",
                                errorType = CloudErrorType.CANCELLED,
                                retryable = false,
                                httpCode = -3,
                            )
                        }
                        if (attempt > 0) {
                            RuntimeEventLog.post("CLOUD_BACKEND", EventSeverity.WARN,
                                "Retry attempt $attempt/${requestMaxAttempts - 1} for ${provider.displayName}")
                            if (!connectivity.awaitOnline(ConnectivityGate.DEFAULT_WAIT_MS)) {
                                return@withRetry CloudProviderAdapter.AdapterResult.Failure(
                                    error = "No network connection",
                                    errorType = CloudErrorType.NETWORK_INTERRUPTION,
                                    retryable = false,
                                )
                            }
                        }
                        val waitedMs = ProviderRateLimiter.shared.acquire(provider)
                        if (waitedMs > 0L) {
                            RuntimeEventLog.post(
                                "CLOUD_BACKEND", EventSeverity.INFO,
                                "RATE_LIMIT_WAIT provider=${provider.name.lowercase()} waitedMs=$waitedMs"
                            )
                        }
                        promptTok = 0
                        compTok = 0
                        var attemptEmittedAnyToken = false
                        val attemptResult = streamWithAutomaticContinuation(
                            adapter = adapter,
                            request = executionRequest,
                            onToken = { token ->
                                executionRequest.cancellationToken.throwIfCancelled()
                                if (!cancelRequested.get() && token.isNotEmpty()) {
                                    attemptEmittedAnyToken = true
                                    thisProviderEmittedAnyToken = true
                                    providerEmittedAnyToken = true
                                    onToken(token)
                                }
                            },
                            onUsage = { p, c -> promptTok = p; compTok = c }
                        )
                        if (attemptEmittedAnyToken && attemptResult is CloudProviderAdapter.AdapterResult.Failure) {
                            attemptResult.copy(retryable = false)
                        } else if (attemptResult is CloudProviderAdapter.AdapterResult.Failure &&
                            !com.airi.assistant.execution.cloud.CloudRetrySafety.retryableBeforeDispatch(
                                request = executionRequest,
                                emittedAnyToken = attemptEmittedAnyToken,
                            )
                        ) {
                            attemptResult.copy(retryable = false)
                        } else {
                            attemptResult
                        }
                    }
                } catch (e: Throwable) {
                    circuitBreaker.release(provider) // cancellation or crash: not the provider's verdict
                    throw e
                }
                return result
            }

            var result = executeProviderRequest(targetRequest)
            if (result is CloudProviderAdapter.AdapterResult.Failure &&
                result.errorType == CloudErrorType.TOOL_SCHEMA_INVALID &&
                targetRequest.toolDefinitions.isNotEmpty() &&
                targetRequest.toolChoice == ExecutionRequest.ToolChoice.AUTO &&
                !thisProviderEmittedAnyToken
            ) {
                RuntimeEventLog.post(
                    "CLOUD_BACKEND", EventSeverity.WARN,
                    "TOOL_SCHEMA_FALLBACK provider=${provider.name.lowercase()} mode=plain_text"
                )
                targetRequest = targetRequest.copy(
                    toolDefinitions = emptyList(),
                    requiresToolCalling = false,
                    toolChoice = ExecutionRequest.ToolChoice.NONE,
                    toolChoiceName = "",
                )
                result = executeProviderRequest(targetRequest)
            }
            recordCircuitOutcome(provider, result)

            if (cancelRequested.get() || request.cancellationToken.isCancelled() ||
                (result is CloudProviderAdapter.AdapterResult.Failure &&
                    result.errorType == CloudErrorType.CANCELLED)
            ) {
                onFailure(ExecutionFailure(
                    type = ExecutionFailure.Type.CANCELLED,
                    stage = ExecutionFailure.Stage.PROVIDER,
                    code = "request_cancelled",
                    providerId = provider.name.lowercase(),
                    partialOutputExists = providerEmittedAnyToken,
                ))
                return
            }

            when (result) {
                is CloudProviderAdapter.AdapterResult.Success -> {
                    request.cancellationToken.throwIfCancelled()
                    if (result.fullText.isBlank()) {
                        lastError = "Cloud provider completed without response text"
                        lastFailure = ExecutionFailure(
                            type = ExecutionFailure.Type.EMPTY_RESPONSE,
                            stage = ExecutionFailure.Stage.RESPONSE,
                            code = "provider_empty_response",
                            providerId = provider.name.lowercase(),
                            modelId = targetRequest.resolvedModelId.takeIf { it.isNotBlank() },
                            partialOutputExists = providerEmittedAnyToken,
                            recoveryAction = ExecutionFailure.RecoveryAction.START_NEW_REQUEST,
                        )
                        if (providerEmittedAnyToken) {
                            onFailure(lastFailure)
                            return
                        }
                        continue
                    }
                    val executedModel = result.executedModelId.ifBlank {
                        targetRequest.resolvedModelId.ifBlank { targetRequest.requestedModelId.ifBlank { "configured model" } }
                    }
                    successfulProviderLabel = "${provider.displayName} · $executedModel"
                    if (isFallback) {
                        telemetry?.report(com.airi.assistant.telemetry.AgentTelemetryEvent.RuntimeStateChanged(
                            area = "cloud_failover",
                            state = "succeeded",
                            reasonTag = "provider_switch"
                        ))
                    }
                    RuntimeEventLog.post(
                        "CLOUD_BACKEND", EventSeverity.INFO,
                        "EXECUTED_TARGET provider=${provider.name.lowercase()} model=$executedModel"
                    )
                    // Streaming adapters have already delivered these tokens.
                    // Non-streaming compatible adapters may only return the final text.
                    if (!providerEmittedAnyToken && result.fullText.isNotBlank()) onToken(result.fullText)
                    val totalTokens = promptTok + compTok
                    if (totalTokens > 0) {
                        prefs.recordCloudTokens(totalTokens)
                        runCatching {
                            tokenAccountant?.recordSuccess(
                                provider         = provider,
                                promptTokens     = promptTok,
                                completionTokens = compTok,
                                latencyMs        = result.latencyMs,
                                modelId          = executedModel,
                            )
                        }.onFailure { e ->
                            Log.w(TAG, "tokenAccountant.recordSuccess failed: ${e.message}")
                        }
                    }
                    RuntimeEventLog.post("CLOUD_BACKEND", EventSeverity.INFO,
                        "${provider.displayName} OK: ${result.latencyMs}ms tokens=${promptTok}p+${compTok}c")
                    _totalLatencyMs.addAndGet(System.currentTimeMillis() - requestStart); _globalTotalLatencyMs.addAndGet(System.currentTimeMillis() - requestStart)
                    request.cancellationToken.throwIfCancelled()
                    onComplete(
                        result.fullText,
                        result.latencyMs,
                            result.completion.copy(
                                providerId = provider.name.lowercase(),
                                requestedModelId = request.requestedModelId,
                                requestedProviderId = request.requestedProviderId,
                                resolvedModelId = executedModel,
                                resolvedProviderId = provider.name.lowercase(),
                                fallbackReason = if (isFallback) lastError.take(160) else null,
                                promptTokens = promptTok,
                                completionTokens = compTok,
                                usageSource = CompletionMetadata.USAGE_EXACT_PROVIDER,
                            ),
                    )
                    return   // Success — do NOT continue to next provider
                }
                is CloudProviderAdapter.AdapterResult.Failure -> {
                    lastError = buildUserErrorMessage(result.errorType, result.error, provider)
                    lastFailure = CloudExecutionFailureMapper.map(
                        errorType = result.errorType,
                        providerId = provider.name.lowercase(),
                        modelId = targetRequest.resolvedModelId.ifBlank { null },
                        retryable = result.retryable,
                        retryAfterMs = result.retryAfterMs,
                        partialOutputExists = providerEmittedAnyToken,
                        safeMessage = lastError,
                    )
                    RuntimeEventLog.post(
                        "CLOUD_BACKEND",
                        EventSeverity.ERROR,
                        "${provider.displayName} failed type=${result.errorType} http=${result.httpCode} errorChars=${result.error.length}"
                    )
                    Log.w(
                        TAG,
                        "CloudBackend failure provider=${provider.name} type=${result.errorType} http=${result.httpCode} errorChars=${result.error.length}"
                    )
                    if (providerEmittedAnyToken) {
                        // Never retry or switch providers after visible output:
                        // a second response would duplicate/mix the user-visible prefix.
                        onFailure(lastFailure)
                        return
                    }
                    // Permanent failures identify a bad request/configuration/model;
                    // failing over would hide the actionable cause and can violate
                    // the user's selected-provider contract.
                    if (!result.retryable && result.errorType !in setOf(
                            CloudErrorType.CONNECTION_LOST,
                            CloudErrorType.TIMEOUT,
                            CloudErrorType.SERVER_ERROR,
                            CloudErrorType.RATE_LIMITED
                        )
                    ) {
                        onFailure(lastFailure)
                        return
                    }
                    // Continue to next provider only for transient failures.
                }
            }
        }

        // All providers in the failover chain failed.
        RuntimeEventLog.post(
            "CLOUD_BACKEND",
            EventSeverity.ERROR,
            "All ${providerQueue.size} cloud provider(s) failed. lastErrorChars=${lastError.length}"
        )
        
        if (providerQueue.size > 1) {
            telemetry?.report(com.airi.assistant.telemetry.AgentTelemetryEvent.RuntimeStateChanged(
                area = "cloud_failover",
                state = "exhausted",
                reasonTag = "all_providers_failed"
            ))
        }
        _errorCount.incrementAndGet(); _globalErrorCount.incrementAndGet()
        onFailure(lastFailure.copy(safeMessage = lastError))
        } finally {
            activeRequestJob = null
        }
    }

    /** Feeds one provider attempt's outcome into the circuit breaker. */
    private fun recordCircuitOutcome(provider: CloudProvider, result: CloudProviderAdapter.AdapterResult) {
        when (result) {
            is CloudProviderAdapter.AdapterResult.Success -> circuitBreaker.recordSuccess(provider)
            is CloudProviderAdapter.AdapterResult.Failure -> {
                // Network-class errors while the device itself is offline say nothing about the provider.
                val deviceOffline = ProviderCircuitBreaker.isNetworkClass(result.errorType) && !connectivity.isOnline()
                if (deviceOffline || result.errorType == CloudErrorType.CANCELLED) {
                    circuitBreaker.release(provider)
                } else {
                    circuitBreaker.recordFailure(provider, result.errorType, result.retryAfterMs)
                }
            }
        }
    }

    /**
     * Waits for the network when the device is offline. Returns false (after reporting a clear
     * error) if it does not return in time or the request was cancelled meanwhile.
     */
    private suspend fun awaitNetworkOrReport(
        request: ExecutionRequest,
        onFailure: suspend (ExecutionFailure) -> Unit,
    ): Boolean {
        if (connectivity.isOnline()) return true
        RuntimeEventLog.post("CLOUD_BACKEND", EventSeverity.WARN, "Offline before dispatch — waiting for network")
        val back = connectivity.awaitOnline(ConnectivityGate.DEFAULT_WAIT_MS)
        request.cancellationToken.throwIfCancelled()
        if (cancelRequested.get()) {
            onFailure(ExecutionFailure(
                type = ExecutionFailure.Type.CANCELLED,
                stage = ExecutionFailure.Stage.PROVIDER,
                code = "request_cancelled_while_waiting_for_network",
            ))
            return false
        }
        if (!back) {
            onFailure(ExecutionFailure(
                type = ExecutionFailure.Type.NETWORK_UNAVAILABLE,
                stage = ExecutionFailure.Stage.PROVIDER,
                code = "network_unavailable_before_dispatch",
                retryable = true,
                recoveryAction = ExecutionFailure.RecoveryAction.RETRY_AFTER_DELAY,
                safeMessage = "No internet connection. The request was not sent; check your connection and try again.",
            ))
            return false
        }
        return true
    }

    /** Continue length-limited cloud responses internally instead of asking the user to tap Continue. */
    private suspend fun streamWithAutomaticContinuation(
        adapter: CloudProviderAdapter,
        request: ExecutionRequest,
        onToken: suspend (String) -> Unit,
        onUsage: suspend (Int, Int) -> Unit,
    ): CloudProviderAdapter.AdapterResult {
        val aggregate = StringBuilder()
        var nextRequest = request
        var totalPromptTokens = 0
        var totalCompletionTokens = 0
        var lastSuccess: CloudProviderAdapter.AdapterResult.Success? = null

        repeat(CloudContinuationPolicy.MAX_HOPS) { hop ->
            request.cancellationToken.throwIfCancelled()
            val hopText = StringBuilder()
            val result = adapter.streamGenerate(
                request = nextRequest,
                onToken = { token ->
                    request.cancellationToken.throwIfCancelled()
                    hopText.append(token)
                    // Preserve normal token-by-token streaming for the first
                    // provider request. Continuation hops are held briefly so
                    // overlap removal can prevent duplicated text.
                    if (hop == 0 && token.isNotEmpty()) onToken(token)
                },
                onUsage = { prompt, completion ->
                    totalPromptTokens += prompt
                    totalCompletionTokens += completion
                },
            )
            if (result is CloudProviderAdapter.AdapterResult.Failure) {
                val partial = hopText.toString()
                val canResume = CloudContinuationPolicy.canResumeFailedStream(
                    errorType = result.errorType,
                    retryable = result.retryable,
                    partialText = partial,
                    structuredOutput = request.requiresStructuredOutput || request.structuredOutput != null,
                    // Optional tools are safe here: AgentLoop executes them only
                    // after a complete successful response returns. Forced tool
                    // turns are excluded because retrying could change the action.
                    forcedToolCall = request.toolChoice != ExecutionRequest.ToolChoice.AUTO,
                ) && !request.requiresVision && request.imageParts.isEmpty() &&
                    request.inlineDataParts.isEmpty()
                if (!canResume || hop >= CloudContinuationPolicy.MAX_HOPS - 1) return result
                // The stream died mid-answer: do not resume into a dead network. Wait for it to return
                // (bounded); if it does not, hand back the failure so the partial text is preserved.
                if (!connectivity.awaitOnline(ConnectivityGate.DEFAULT_WAIT_MS)) return result

                if (hop == 0) {
                    // The first hop is streamed live, so its partial text is already
                    // visible. Later hops are buffered to allow overlap removal.
                    aggregate.append(partial)
                } else {
                    val overlap = CloudContinuationPolicy.safeOverlapToDrop(aggregate.toString(), partial)
                    val suffix = partial.drop(overlap)
                    aggregate.append(suffix)
                    if (suffix.isNotEmpty()) onToken(suffix)
                }
                val remainingOutputTokens = CloudContinuationPolicy.remainingOutputTokens(
                    totalRequestedTokens = request.maxTokens,
                    reportedCompletionTokens = totalCompletionTokens,
                    aggregateText = aggregate.toString(),
                )
                if (remainingOutputTokens <= 0) return result

                val continuationPrompt = CloudContinuationPolicy.CONTINUATION_PROMPT
                nextRequest = request.copy(
                    prompt = continuationPrompt,
                    maxTokens = remainingOutputTokens,
                    estimatedPromptTokens = CloudContinuationPolicy.continuationPromptEstimate(
                        basePromptTokens = request.estimatedPromptTokens,
                        aggregateText = aggregate.toString(),
                        continuationPrompt = continuationPrompt,
                    ),
                    conversationHistory = request.conversationHistory + listOf(
                        ExecutionRequest.ConversationTurn("user", request.prompt),
                        ExecutionRequest.ConversationTurn("assistant", aggregate.toString()),
                    ),
                    imageParts = emptyList(),
                    inlineDataParts = emptyList(),
                    attachmentTrace = null,
                )
                if (!canFitRequest(nextRequest)) {
                    RuntimeEventLog.post(
                        "CLOUD_BACKEND",
                        EventSeverity.WARN,
                        "Partial response recovery stopped: accumulated context exceeds provider budget",
                    )
                    return result
                }
                RuntimeEventLog.post(
                    "CLOUD_BACKEND",
                    EventSeverity.WARN,
                    "Resuming partial response after transient ${result.errorType} provider=${adapter.providerId} hop=${hop + 1}/${CloudContinuationPolicy.MAX_HOPS}",
                )
                return@repeat
            }

            val success = result as CloudProviderAdapter.AdapterResult.Success
            request.cancellationToken.throwIfCancelled()
            val emitted = success.fullText.ifBlank { hopText.toString() }
            if (emitted.isBlank()) {
                onUsage(totalPromptTokens, totalCompletionTokens)
                return success.copy(
                    fullText = aggregate.toString(),
                    promptTokens = totalPromptTokens,
                    completionTokens = totalCompletionTokens,
                    completion = success.completion.copy(continuationHops = hop),
                )
            }
            if (hop == 0) {
                aggregate.append(emitted)
            } else {
                val overlap = CloudContinuationPolicy.safeOverlapToDrop(aggregate.toString(), emitted)
                val suffix = emitted.drop(overlap)
                aggregate.append(suffix)
                if (suffix.isNotEmpty()) onToken(suffix)
            }
            lastSuccess = success

            if (!CloudContinuationPolicy.shouldContinue(success.completion.reason) ||
                hop == CloudContinuationPolicy.MAX_HOPS - 1
            ) {
                onUsage(totalPromptTokens, totalCompletionTokens)
                return success.copy(
                    fullText = aggregate.toString(),
                    promptTokens = totalPromptTokens,
                    completionTokens = totalCompletionTokens,
                    completion = success.completion.copy(continuationHops = hop),
                )
            }

            val remainingOutputTokens = CloudContinuationPolicy.remainingOutputTokens(
                totalRequestedTokens = request.maxTokens,
                reportedCompletionTokens = totalCompletionTokens,
                aggregateText = aggregate.toString(),
            )
            if (remainingOutputTokens == 0) {
                onUsage(totalPromptTokens, totalCompletionTokens)
                return success.copy(
                    fullText = aggregate.toString(),
                    promptTokens = totalPromptTokens,
                    completionTokens = totalCompletionTokens,
                    completion = success.completion.copy(continuationHops = hop),
                )
            }

            RuntimeEventLog.post(
                "CLOUD_BACKEND",
                EventSeverity.INFO,
                "Automatic continuation hop=${hop + 1}/${CloudContinuationPolicy.MAX_HOPS} provider=${adapter.providerId} chars=${aggregate.length}",
            )
            val continuationPrompt = CloudContinuationPolicy.CONTINUATION_PROMPT
            nextRequest = request.copy(
                prompt = continuationPrompt,
                maxTokens = remainingOutputTokens,
                estimatedPromptTokens = CloudContinuationPolicy.continuationPromptEstimate(
                    basePromptTokens = request.estimatedPromptTokens,
                    aggregateText = aggregate.toString(),
                    continuationPrompt = continuationPrompt,
                ),
                conversationHistory = request.conversationHistory + listOf(
                    ExecutionRequest.ConversationTurn("user", request.prompt),
                    ExecutionRequest.ConversationTurn("assistant", aggregate.toString()),
                ),
                imageParts = emptyList(),
                inlineDataParts = emptyList(),
                attachmentTrace = null,
            )
            if (!canFitRequest(nextRequest)) {
                RuntimeEventLog.post(
                    "CLOUD_BACKEND",
                    EventSeverity.WARN,
                    "Automatic continuation stopped: accumulated context exceeds the cloud request budget",
                )
                onUsage(totalPromptTokens, totalCompletionTokens)
                return success.copy(
                    fullText = aggregate.toString(),
                    promptTokens = totalPromptTokens,
                    completionTokens = totalCompletionTokens,
                    completion = success.completion.copy(continuationHops = hop),
                )
            }
        }

        return lastSuccess ?: CloudProviderAdapter.AdapterResult.Failure(
            error = "Cloud provider returned no response",
            errorType = CloudErrorType.UNKNOWN,
            retryable = false,
        )
    }

    override suspend fun generate(request: ExecutionRequest): ExecutionResult =
        withContext(Dispatchers.IO) {
            if (cancelRequested.get()) {
                return@withContext ExecutionResult.Failure(
                    error = "Cancelled",
                    origin = ExecOrigin.CLOUD,
                    retryable = false,
                    code = "cancelled",
                )
            }
            if (!canFitRequest(request)) {
                return@withContext ExecutionResult.Failure(
                    error = "Cloud context budget exceeded before request dispatch",
                    origin = ExecOrigin.CLOUD,
                    retryable = false,
                    code = "context_limit",
                )
            }
            when (val guard = NetworkGuard.evaluate(prefs)) {
                is NetworkGuard.Decision.Block -> ExecutionResult.Failure(
                    error = guard.reason, origin = ExecOrigin.CLOUD,
                    retryable = false, code = "network_blocked"
                )
                NetworkGuard.Decision.Allow -> {
                    val provider = request.requestedProviderId
                        .takeIf { it.isNotBlank() }
                        ?.let { id -> CloudProvider.entries.firstOrNull { it.name.equals(id, ignoreCase = true) } }
                        ?: prefs.preferredProvider.takeUnless { it == CloudProvider.BRAVE }
                        ?: CloudProvider.GEMINI
                    if (provider == CloudProvider.BRAVE) {
                        return@withContext ExecutionResult.Failure(
                            error = "Brave Search is not an LLM provider",
                            origin = ExecOrigin.CLOUD,
                            retryable = false, code = "invalid_provider"
                        )
                    }
                    val resolvedModel = CloudAdapterFactory.resolveRequestedModel(provider, request)
                    if (provider == CloudProvider.OPENROUTER) {
                        val liveModels = com.airi.assistant.execution.cloud.OpenRouterModelRegistry.refresh()
                        if (resolvedModel != null && liveModels.isNotEmpty() && resolvedModel !in liveModels) {
                            return@withContext ExecutionResult.Failure(
                                error = "Selected OpenRouter model is unavailable: $resolvedModel",
                                origin = ExecOrigin.CLOUD,
                                retryable = false, code = "model_unavailable"
                            )
                        }
                    }
                    var targetRequest = request.copy(
                        resolvedProviderId = provider.name.lowercase(),
                        resolvedModelId = resolvedModel.orEmpty()
                    )
                    val adapter = adapterProvider.create(provider, context, targetRequest, transport)
                    if (!adapter.isAvailable) {
                        return@withContext ExecutionResult.Failure(
                            error = "${provider.displayName}: no API key",
                            origin = ExecOrigin.CLOUD,
                            retryable = false, code = "not_configured"
                        )
                    }
                    val startMs = System.currentTimeMillis()
                    val fullText = StringBuilder()
                    var providerEmittedAnyToken = false
                    val requestMaxAttempts = RetryPolicy.maxAttemptsForPrompt(
                        estimatedPromptTokens = request.estimatedPromptTokens,
                        configuredMaxAttempts = MAX_RETRIES,
                    )
                    var result = RetryPolicy.withRetry(requestMaxAttempts) { attempt ->
                        request.cancellationToken.throwIfCancelled()
                        val waitedMs = ProviderRateLimiter.shared.acquire(provider)
                        if (waitedMs > 0L) {
                            RuntimeEventLog.post(
                                "CLOUD_BACKEND", EventSeverity.INFO,
                                "RATE_LIMIT_WAIT provider=${provider.name.lowercase()} waitedMs=$waitedMs",
                            )
                        }
                        var attemptEmittedAnyToken = false
                        val attemptResult = adapter.streamGenerate(targetRequest, onToken = {
                            attemptEmittedAnyToken = attemptEmittedAnyToken || it.isNotEmpty()
                            providerEmittedAnyToken = providerEmittedAnyToken || it.isNotEmpty()
                            fullText.append(it)
                        })
                        if (attemptEmittedAnyToken && attemptResult is CloudProviderAdapter.AdapterResult.Failure) {
                            attemptResult.copy(retryable = false)
                        } else if (attemptResult is CloudProviderAdapter.AdapterResult.Failure &&
                            !com.airi.assistant.execution.cloud.CloudRetrySafety.retryableBeforeDispatch(
                                request = request,
                                emittedAnyToken = attemptEmittedAnyToken,
                            )
                        ) {
                            attemptResult.copy(retryable = false)
                        } else {
                            attemptResult
                        }
                    }
                    if (result is CloudProviderAdapter.AdapterResult.Failure &&
                        result.errorType == CloudErrorType.TOOL_SCHEMA_INVALID &&
                        targetRequest.toolDefinitions.isNotEmpty() &&
                        targetRequest.toolChoice == ExecutionRequest.ToolChoice.AUTO &&
                        !providerEmittedAnyToken
                    ) {
                        RuntimeEventLog.post(
                            "CLOUD_BACKEND", EventSeverity.WARN,
                            "TOOL_SCHEMA_FALLBACK provider=${provider.name.lowercase()} mode=plain_text"
                        )
                        targetRequest = targetRequest.copy(
                            toolDefinitions = emptyList(),
                            requiresToolCalling = false,
                            toolChoice = ExecutionRequest.ToolChoice.NONE,
                            toolChoiceName = "",
                        )
                        result = RetryPolicy.withRetry(requestMaxAttempts) { attempt ->
                            request.cancellationToken.throwIfCancelled()
                            ProviderRateLimiter.shared.acquire(provider)
                            adapter.streamGenerate(targetRequest, onToken = { token ->
                                providerEmittedAnyToken = providerEmittedAnyToken || token.isNotEmpty()
                                fullText.append(token)
                            })
                        }
                    }
                    when (result) {
                        is CloudProviderAdapter.AdapterResult.Success ->
                            ExecutionResult.Success(
                                fullText = result.fullText,
                                origin = ExecOrigin.CLOUD,
                                latencyMs = System.currentTimeMillis() - startMs,
                                provider = provider.name
                            )
                        is CloudProviderAdapter.AdapterResult.Failure ->
                            ExecutionResult.Failure(
                                error = result.error, origin = ExecOrigin.CLOUD,
                                retryable = result.retryable,
                                code = result.errorType.name.lowercase()
                            )
                    }
                }
            }
        }

    private fun buildUserErrorMessage(type: CloudErrorType, raw: String, provider: CloudProvider): String =
        when (type) {
            CloudErrorType.UNAUTHORIZED     -> "Invalid API key for ${provider.displayName}. Check Settings → API Keys."
            CloudErrorType.MODEL_NOT_FOUND  -> "The selected model is not available at ${provider.displayName}. Choose another model."
            CloudErrorType.QUOTA_EXCEEDED,
            CloudErrorType.CREDIT_EXHAUSTED -> "${provider.displayName} quota or credits exhausted. Check your billing dashboard."
            CloudErrorType.SPEND_LIMIT     -> "${provider.displayName} spending limit reached. Review the provider budget."
            CloudErrorType.RATE_LIMITED     -> "${provider.displayName} is rate-limiting requests. Please wait a moment."
            CloudErrorType.CONTEXT_LENGTH   -> "Prompt too long for ${provider.displayName}. Try a shorter message."
            CloudErrorType.CONTENT_FILTERED -> "Your message was filtered by ${provider.displayName}'s safety policy."
            CloudErrorType.TIMEOUT          -> "${provider.displayName} timed out. Check your internet connection."
            CloudErrorType.CONNECTION_LOST,
            CloudErrorType.NETWORK_INTERRUPTION -> "Connection to ${provider.displayName} was interrupted."
            CloudErrorType.CANCELLED        -> "Request cancelled."
            CloudErrorType.SERVER_ERROR,
            CloudErrorType.TEMPORARY_OVERLOAD,
            CloudErrorType.PROVIDER_OVERLOADED -> "${provider.displayName} is experiencing temporary issues. Try again."
            CloudErrorType.INVALID_REQUEST  -> "The cloud provider rejected this request. Review the model settings and try again."
            CloudErrorType.TOOL_SCHEMA_INVALID -> "${provider.displayName} rejected AIRI's tool schema. Update AIRI or disable tools for this request."
            CloudErrorType.AGENT_TIMEOUT -> "AIRI execution timed out before the request completed."
            CloudErrorType.INTERNAL_ERROR -> "AIRI encountered an internal execution error. Please try again."
            CloudErrorType.UNKNOWN          -> "The cloud provider returned an unexpected error. Please try again."
        }

    companion object {
        private const val TAG         = "AIRI_CloudBackend"
        private const val MAX_RETRIES = 3
        private const val UNKNOWN_CLOUD_ERROR = "Unknown cloud error"
        
        private val _globalRequestCount  = java.util.concurrent.atomic.AtomicInteger(0)
        private val _globalErrorCount    = java.util.concurrent.atomic.AtomicInteger(0)
        private val _globalTotalLatencyMs = java.util.concurrent.atomic.AtomicLong(0)

        fun globalStats(): NetworkStats = NetworkStats(
            requestCount = _globalRequestCount.get(),
            errorCount   = _globalErrorCount.get(),
            avgLatencyMs = if (_globalRequestCount.get() > 0)
                _globalTotalLatencyMs.get() / _globalRequestCount.get() else 0L
        )

        /**
         * Priority order for automatic cloud provider failover.
         * When the preferred provider exhausts retries, the backend tries
         * each provider in this list (skipping unavailable ones and the primary).
         *
         * Ordered by: reliability > latency > cost.
         */
        private val FAILOVER_PRIORITY = listOf(
            CloudProvider.OPENAI,
            CloudProvider.ANTHROPIC,
            CloudProvider.GEMINI,
            CloudProvider.OPENROUTER,
            CloudProvider.KIMI,
            CloudProvider.CUSTOM
        )
    }
}
