package com.airi.assistant.execution

import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicBoolean

/** Serializes one backend attempt's callbacks against stale generations, cancellation, and terminal delivery. */
internal class BackendCallbackGuard(
    private val generationGate: ExecutionGenerationGate,
    private val generationId: Long,
    private val cancellationToken: CancellationToken,
) {
    private val callbackMutex = Mutex()
    private val terminalDelivered = AtomicBoolean(false)

    fun isCurrent(): Boolean =
        generationGate.accepts(generationId) && !cancellationToken.isCancelled()

    fun acceptsToken(): Boolean = isCurrent() && !terminalDelivered.get()

    /** Holds the callback lock through delivery so terminal cannot overtake an accepted token. */
    suspend fun deliverToken(deliver: suspend () -> Unit): Boolean {
        callbackMutex.lock()
        try {
            if (!acceptsToken()) return false
            deliver()
            return true
        } finally {
            callbackMutex.unlock()
        }
    }

    suspend fun tryStartTerminal(): Boolean {
        callbackMutex.lock()
        try {
            return isCurrent() && terminalDelivered.compareAndSet(false, true)
        } finally {
            callbackMutex.unlock()
        }
    }

    fun wasTerminalDelivered(): Boolean = terminalDelivered.get()
}
