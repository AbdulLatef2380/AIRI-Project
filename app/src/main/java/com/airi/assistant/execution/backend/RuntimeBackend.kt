package com.airi.assistant.execution.backend

import com.airi.assistant.execution.CapabilityProfile
import com.airi.assistant.execution.ExecOrigin
import com.airi.assistant.execution.ExecutionRequest
import com.airi.assistant.execution.ExecutionResult
import com.airi.assistant.execution.CompletionMetadata
import com.airi.assistant.execution.ExecutionFailure

/**
 * Contract every runtime backend must satisfy.
 *
 * Threading: [generateStream] may be called from any dispatcher; backends
 * dispatch internally to the appropriate thread (llamaDispatcher / IO).
 *
 * Cancellation: [cancelStream] is non-blocking and lock-free. It propagates
 * the cancel signal to the underlying engine (native flag, HTTP close, etc.)
 * within one processing unit (chunk / network read), bounding cancel latency.
 *
 * Error handling: errors are surfaced via [onError], never thrown from
 * [generateStream]. Exactly one of [onComplete] or [onError] is guaranteed.
 */
interface RuntimeBackend {

    val id: String
    val displayName: String
    val capabilities: CapabilityProfile
    val origin: ExecOrigin
    val isAvailable: Boolean
    /** Human-readable identity of the backend/provider that produced the last success. */
    val sourceLabel: String get() = displayName

    /**
     * Signal cancellation of any in-flight [generateStream] call.
     * Non-blocking, lock-free. Default no-op for backends without extra cancel mechanism.
     */
    fun cancelStream() {}

    /**
     * Bind a request to this backend's actual execution target.
     * Backends may override this when a fallback crosses model namespaces.
     */
    fun rebindForExecution(request: ExecutionRequest): ExecutionRequest = request

    suspend fun generateStream(
        request:    ExecutionRequest,
        onToken:    suspend (String) -> Unit,
        onComplete: suspend (String, Long, CompletionMetadata) -> Unit,
        onError:    suspend (String) -> Unit
    )

    /**
     * Typed failure boundary. Legacy backends remain source-compatible; their
     * prose is deliberately not parsed and maps to an origin-scoped fallback.
     */
    suspend fun generateStreamWithFailure(
        request: ExecutionRequest,
        onToken: suspend (String) -> Unit,
        onComplete: suspend (String, Long, CompletionMetadata) -> Unit,
        onFailure: suspend (ExecutionFailure) -> Unit,
    ) {
        var emittedAnyToken = false
        generateStream(
            request = request,
            onToken = { token ->
                if (token.isNotEmpty()) emittedAnyToken = true
                onToken(token)
            },
            onComplete = onComplete,
            onError = { onFailure(ExecutionFailure.legacy(origin, emittedAnyToken)) },
        )
    }

    suspend fun generate(request: ExecutionRequest): ExecutionResult
}
