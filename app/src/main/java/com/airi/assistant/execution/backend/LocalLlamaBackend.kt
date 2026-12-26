package com.airi.assistant.execution.backend

import android.util.Log
import com.airi.assistant.ai.LlamaManager
import com.airi.assistant.ai.ModelCapabilities
import com.airi.assistant.ai.ModelManager
import com.airi.assistant.execution.CapabilityProfile
import com.airi.assistant.ai.context.ContextBudget
import com.airi.assistant.execution.ExecOrigin
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.CompletionMetadata
import com.airi.assistant.execution.ExecutionResult
import com.airi.assistant.execution.CancellationToken
import com.airi.assistant.execution.accounting.TokenAccountant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the callback channel and its cancellation registrations. The injected
 * cancellation action is also the narrow fake/native seam for no-JNI tests.
 */
@OptIn(InternalCoroutinesApi::class)
internal class LocalLlamaCallbackBridge<T>(
    token: CancellationToken,
    coroutineJob: Job?,
    private val cancelNative: (CancellationException) -> Unit,
) {
    val events = Channel<T>(Channel.UNLIMITED)
    private val nativeActive = AtomicBoolean(false)

    private fun cancel(cause: CancellationException) {
        events.cancel(cause)
        if (nativeActive.compareAndSet(true, false)) {
            runCatching { cancelNative(cause) }
        }
    }

    private val tokenRegistration = token.invokeOnCancellation {
        cancel(CancellationException("Execution cancelled"))
    }
    private val jobRegistration = coroutineJob?.invokeOnCompletion(
        onCancelling = true,
        invokeImmediately = true,
    ) { cause ->
        if (cause != null) {
            val cancellationCause = cause as? CancellationException
                ?: CancellationException("Local llama coroutine cancelled").apply {
                    initCause(cause)
                }
            cancel(cancellationCause)
        }
    }

    fun trySend(event: T) = events.trySend(event)
    fun markStarted() {
        nativeActive.set(true)
    }

    fun finish() {
        nativeActive.set(false)
        events.close()
    }

    fun dispose() {
        tokenRegistration.close()
        jobRegistration?.dispose()
    }
}

/**
 * Local llama.cpp runtime backend.
 *
 * Wraps [LlamaManager] and exposes it through the [RuntimeBackend] interface
 * so [RuntimeRouter] and [HybridOrchestrator] can treat local inference
 * identically to cloud inference — both as interchangeable capability-declared
 * backends.
 *
 * ## Token Accounting ()
 * When [tokenAccountant] is provided, each successful generation is recorded via
 * [TokenAccountant.recordLocal]. The character length of the full generated text
 * is used as the token count input (estimation mode); the actual native
 * nativeTokenCount is not surfaced through the [RuntimeBackend] interface.
 * Recording uses [TokenAccountant.LOCAL_CHARS_PER_TOKEN] for the conversion.
 *
 * ## Capability profile
 * Built lazily from the currently loaded model's detected capabilities.
 * Vision support is true only when an mmproj projector is loaded.
 * Context window is conservatively reported as 4096 tokens.
 *
 * ## Availability
 * [isAvailable] is true only when a model is loaded. The router uses this
 * to route to cloud when local is genuinely unavailable.
 *
 * ## Streaming
 * Delegates entirely to [LlamaManager.generateStream] — the existing
 * lifecycle-lock, watchdog, and cancellation behaviour is preserved.
 *
 * ## Batch generation
 * [generate] collects the streaming output via [CompletableDeferred],
 * suspending the caller until [LlamaManager]'s onComplete or onError
 * callbacks fire. Used by tool pipelines and tests only.
 */
class LocalLlamaBackend(
    private val llamaManager:    LlamaManager,
    private val tokenAccountant: TokenAccountant? = null
) : RuntimeBackend {

    override val id:          String     = "local_llama"
    override val displayName: String     = "Local (llama.cpp)"
    override val origin:      ExecOrigin = ExecOrigin.LOCAL

    /**
     * SPRINT 1: Capability profile derived from the live ContextBudget.
     *
     * Before Sprint 1 this returned CapabilityProfile.LOCAL_CPU.copy(supportsVision=...)
     * which hardcoded maxContextTokens=4096 and supportsLongContext=false regardless of
     * the actual loaded model. Now it calls CapabilityProfile.forLocalModel() with the
     * live budget from LlamaManager so:
     *   - maxContextTokens = actual nCtx from getNCtx() (e.g. 8192, 32768)
     *   - supportsLongContext = true for 8K+ models → router won't wrongly
     *     send long-context requests to cloud when a capable local model is loaded.
     */
    override val capabilities: CapabilityProfile
        get() {
            val model     = ModelManager.getCurrent()
            val hasVision = model?.let {
                runCatching { ModelCapabilities.detect(it).vision }.getOrDefault(false)
            } ?: false
            val budget = llamaManager.contextBudget
            return if (budget.nCtx > ContextBudget.UNLOADED.nCtx || model != null) {
                CapabilityProfile.forLocalModel(budget, hasVision)
            } else {
                CapabilityProfile.LOCAL_CPU.copy(supportsVision = hasVision)
            }
        }

    override val isAvailable: Boolean
        get() = ModelManager.getCurrent() != null
        // LlamaManager protects concurrent access via its internal Mutex.
        // We do not expose an isGenerating flag — the backend simply
        // attempts the call; if a generation is already running it will
        // queue behind the Mutex and proceed when the lock is released.

    /**
     * Propagate cancellation to the native engine.
     * Previously missing: HybridOrchestrator.cancel() set its own AtomicBoolean
     * but never reached LlamaNative.nativeCancel(), letting llama_decode() run
     * unchecked for the full prefill duration (~180 s) — the direct ANR cause.
     * Lock-free: only sets atomics, never acquires lifecycleLock.
     */
    override fun cancelStream() {
        Log.i(TAG, "cancelStream() → propagating to LlamaManager")
        llamaManager.cancelStream()
    }

    override fun rebindForExecution(request: ExecutionRequest): ExecutionRequest {
        val loadedModelId = ModelManager.getCurrent()?.id.orEmpty()
        return request.copy(
            requestedProviderId = "local",
            requestedModelId = loadedModelId,
            resolvedProviderId = "local",
            resolvedModelId = loadedModelId,
        )
    }

    /** Event type used to bridge non-suspend LlamaManager callbacks to suspend callers. */
    private sealed class LlamaEvent {
        data class Token(val value: String)                      : LlamaEvent()
        data class Complete(val text: String, val latency: Long) : LlamaEvent()
        data class Cancelled(val text: String)                   : LlamaEvent()
        data class Error(val message: String)                    : LlamaEvent()
    }

    override suspend fun generateStream(
        request:    ExecutionRequest,
        onToken:    suspend (String) -> Unit,
        onComplete: suspend (String, Long, CompletionMetadata) -> Unit,
        onError:    suspend (String)       -> Unit
    ) {
        request.cancellationToken.throwIfCancelled()
        if (!isAvailable) {
            onError("LocalLlamaBackend: no model loaded")
            return
        }
        request.sendableContentError()?.let { error ->
            onError(error)
            return
        }
        LocalAttachmentRequestPolicy.rejectionReason(request)?.let { error ->
            onError(error)
            return
        }
        if (!capabilities.canFit(request)) {
            onError("Local context budget exceeded before generation")
            return
        }
        if (request.requiresToolCalling && request.toolDefinitions.isEmpty()) {
            onError("Local tool execution was requested without an admitted tool definition")
            return
        }
        val requestedModelId = request.requestedModelId
        val loadedModelId = ModelManager.getCurrent()?.id.orEmpty()
        LocalModelBinding.violation(requestedModelId, loadedModelId, request.sessionTag)?.let { code ->
            // Never silently execute the user's request on a different (or unspecified) model.
            // The caller may route to a compatible backend or surface a precise
            // model-reload action instead of corrupting model ownership.
            Log.w(TAG, "model binding $code requested=$requestedModelId loaded=$loadedModelId")
            onError(LocalModelBinding.userMessage(code))
            return
        }
        val startMs  = System.currentTimeMillis()
        val fullText = StringBuilder()

        val localSystemPrompt = LocalToolCallPromptContract.appendIfMissing(
            request.systemPrompt,
            request.toolDefinitions,
        )
        llamaManager.toolCallGrammar = LocalToolCallGrammar.build(request.toolDefinitions.map { it.name })
        val coroutineJob = currentCoroutineContext()[Job]
        val bridge = LocalLlamaCallbackBridge<LlamaEvent>(
            token = request.cancellationToken,
            coroutineJob = coroutineJob,
            cancelNative = { llamaManager.cancelStream() },
        )
        val events = bridge.events
        try {
          try {
            val started = request.cancellationToken.runIfActive {
                coroutineJob?.ensureActive()
                bridge.markStarted()
                val sampling = llamaManager.samplingValues()
                llamaManager.generateStream(
                prompt         = request.localPrompt.ifBlank { request.prompt },
                systemPrompt   = localSystemPrompt,
                maxTokens      = minOf(request.maxTokens, llamaManager.maxTokensCap() ?: Int.MAX_VALUE),
                temperature    = request.temperature,
                repeatPenalty  = sampling.repeatPenalty,
                topK           = sampling.topK,
                topP           = sampling.topP,
                minP           = sampling.minP,
                presencePenalty  = sampling.presencePenalty,
                frequencyPenalty = sampling.frequencyPenalty,
                penaltyLastN   = sampling.penaltyLastN,
                timeoutMs      = 120_000L,
                onToken        = { token ->
                    if (!request.cancellationToken.isCancelled()) {
                        fullText.append(token)
                        bridge.trySend(LlamaEvent.Token(token))
                    } else {
                        llamaManager.cancelStream()
                    }
                },
                onComplete     = { _ ->
                    if (!request.cancellationToken.isCancelled()) {
                        bridge.trySend(LlamaEvent.Complete(fullText.toString(), System.currentTimeMillis() - startMs))
                    } else {
                        bridge.trySend(LlamaEvent.Cancelled(fullText.toString()))
                    }
                    bridge.finish()
                },
                onError        = { error ->
                    Log.w(TAG, "generateStream error: $error")
                    bridge.trySend(LlamaEvent.Error(error))
                    bridge.finish()
                },
                onStallWarning = {
                    Log.w(TAG, "generateStream: stall warning")
                }
                )
            }
            if (!started) request.cancellationToken.throwIfCancelled()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "generateStream invocation failed", t)
            bridge.trySend(LlamaEvent.Error(t.message ?: "Local inference failed"))
            bridge.finish()
        }

        // Drain events on the caller's coroutine dispatcher — no thread is blocked.
            for (event in events) {
                request.cancellationToken.throwIfCancelled()
                when (event) {
                    is LlamaEvent.Token    -> onToken(event.value)
                    is LlamaEvent.Complete -> {
                        request.cancellationToken.throwIfCancelled()
                        if (event.text.isBlank()) {
                            onError("Local model completed without a response")
                            continue
                        }

                        // Since nativeTokenCount is not surfaced through this interface.
                        tokenAccountant?.let { accountant ->
                            request.cancellationToken.throwIfCancelled()
                            runCatching {
                                accountant.recordLocal(
                                    tokensGenerated = event.text.length,
                                    latencyMs       = event.latency,
                                    isExactCount    = false
                                )
                            }.onFailure { e ->
                                Log.w(TAG, "tokenAccountant.recordLocal failed: ${e.message}")
                            }
                        }
                        request.cancellationToken.throwIfCancelled()
                        onComplete(
                            event.text,
                            event.latency,
                            CompletionMetadata(
                                providerId = id,
                                rawReason = "local_native_complete",
                                promptTokens = request.estimatedPromptTokens.takeIf { it > 0 },
                                completionTokens = ((event.text.length + 3) / 4).coerceAtLeast(1),
                                usageSource = CompletionMetadata.USAGE_ESTIMATED_LOCAL,
                            ),
                        )
                    }
                    is LlamaEvent.Cancelled -> {
                        request.cancellationToken.throwIfCancelled()
                        onError("Local model cancelled")
                    }
                    is LlamaEvent.Error -> onError(event.message)
                }
            }
        } finally {
            bridge.dispose()
        }
    }

    /**
     * Non-streaming (batch) generation via [CompletableDeferred].
     *
     * [LlamaManager.generateStream] is a non-suspend function that launches
     * async work on its internal llamaDispatcher. The callbacks (onComplete /
     * onError) fire on the Main thread. [CompletableDeferred.await] suspends
     * the caller until one of them fires, making this a clean coroutine bridge.
     */
    override suspend fun generate(request: ExecutionRequest): ExecutionResult {
        request.cancellationToken.throwIfCancelled()
        if (!isAvailable) {
            return ExecutionResult.Failure(
                error     = "No local model loaded",
                origin    = ExecOrigin.LOCAL,
                retryable = false,
                code      = "not_loaded"
            )
        }
        LocalAttachmentRequestPolicy.rejectionReason(request)?.let { error ->
            return ExecutionResult.Failure(
                error = error,
                origin = ExecOrigin.LOCAL,
                retryable = false,
                code = "native_attachments_not_staged",
            )
        }
        if (!capabilities.canFit(request)) {
            return ExecutionResult.Failure(
                error = "Local context budget exceeded before generation",
                origin = ExecOrigin.LOCAL,
                retryable = false,
                code = "context_limit",
            )
        }
        if (request.requiresToolCalling && request.toolDefinitions.isEmpty()) {
            return ExecutionResult.Failure(
                error = "Local tool execution was requested without an admitted tool definition",
                origin = ExecOrigin.LOCAL,
                retryable = false,
                code = "tool_definitions_missing",
            )
        }
        val requestedModelId = request.requestedModelId
        val loadedModelId = ModelManager.getCurrent()?.id.orEmpty()
        LocalModelBinding.violation(requestedModelId, loadedModelId, request.sessionTag)?.let { code ->
            Log.w(TAG, "model binding $code requested=$requestedModelId loaded=$loadedModelId")
            return ExecutionResult.Failure(
                error = LocalModelBinding.userMessage(code),
                origin = ExecOrigin.LOCAL,
                retryable = false,
                code = code,
            )
        }

        val startMs  = System.currentTimeMillis()
        val fullText = StringBuilder()
        val deferred = CompletableDeferred<ExecutionResult>()
        val terminal = AtomicBoolean(false)
        llamaManager.toolCallGrammar = LocalToolCallGrammar.build(request.toolDefinitions.map { it.name })
        val coroutineJob = currentCoroutineContext()[Job]
        val bridge = LocalLlamaCallbackBridge<Unit>(
            token = request.cancellationToken,
            coroutineJob = coroutineJob,
            cancelNative = { cause ->
                llamaManager.cancelStream()
                if (terminal.compareAndSet(false, true)) deferred.cancel(cause)
            },
        )

        try {
            val started = request.cancellationToken.runIfActive {
              coroutineJob?.ensureActive()
              bridge.markStarted()
              val sampling = llamaManager.samplingValues()
              llamaManager.generateStream(
                prompt         = request.localPrompt.ifBlank { request.prompt },
                systemPrompt   = LocalToolCallPromptContract.appendIfMissing(
                    request.systemPrompt,
                    request.toolDefinitions,
                ),
                maxTokens      = minOf(request.maxTokens, llamaManager.maxTokensCap() ?: Int.MAX_VALUE),
                temperature    = request.temperature,
                repeatPenalty  = sampling.repeatPenalty,
                topK           = sampling.topK,
                topP           = sampling.topP,
                minP           = sampling.minP,
                presencePenalty  = sampling.presencePenalty,
                frequencyPenalty = sampling.frequencyPenalty,
                penaltyLastN   = sampling.penaltyLastN,
                timeoutMs      = 90_000L,
                onToken        = { token -> if (!request.cancellationToken.isCancelled()) fullText.append(token) },
                onComplete     = { _ ->
                    if (!request.cancellationToken.isCancelled() && terminal.compareAndSet(false, true)) {
                        val latencyMs = System.currentTimeMillis() - startMs
                        deferred.complete(ExecutionResult.Success(
                            fullText   = fullText.toString(),
                            origin     = ExecOrigin.LOCAL,
                            latencyMs  = latencyMs,
                            tokenCount = fullText.count { it == ' ' } + 1,
                            provider   = "llama.cpp"
                        ))
                    }
                    bridge.finish()
                },
                onError        = { error ->
                    if (terminal.compareAndSet(false, true)) {
                        deferred.complete(ExecutionResult.Failure(
                            error  = error,
                            origin = ExecOrigin.LOCAL,
                            code   = "local_error"
                        ))
                    }
                    bridge.finish()
                },
                onStallWarning = {
                    Log.w(TAG, "generate: stall warning")
                }
              )
            }
            if (!started) request.cancellationToken.throwIfCancelled()
        } catch (e: kotlinx.coroutines.CancellationException) {
            bridge.dispose()
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "generate invocation failed", t)
            bridge.finish()
            deferred.complete(ExecutionResult.Failure(
                error = t.message ?: "Local inference failed",
                origin = ExecOrigin.LOCAL,
                retryable = false,
                code = "local_invocation_error"
            ))
        }

        // Await the result in suspend context — this is the correct place to call
        // suspend functions. tokenAccountant.recordLocal is a suspend fun (uses Mutex)
        // and cannot be called inside the non-suspend onComplete lambda above.
        
        try {
            request.cancellationToken.throwIfCancelled()
            val result = deferred.await()
            request.cancellationToken.throwIfCancelled()
            if (result is ExecutionResult.Success) {
                tokenAccountant?.let { accountant ->
                    request.cancellationToken.throwIfCancelled()
                    runCatching {
                        accountant.recordLocal(
                            tokensGenerated = result.fullText.length,
                            latencyMs       = result.latencyMs,
                            isExactCount    = false
                        )
                    }.onFailure { e ->
                        Log.w(TAG, "tokenAccountant.recordLocal failed: ${e.message}")
                    }
                }
            }
            request.cancellationToken.throwIfCancelled()
            return result
        } finally {
            bridge.dispose()
        }
    }

    companion object {
        private const val TAG = "AIRI_LocalLlamaBackend"
    }
}
