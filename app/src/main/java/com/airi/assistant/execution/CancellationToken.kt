package com.airi.assistant.execution

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException

/** Explicit cooperative cancellation signal shared by request, stream, and tool layers. */
class CancellationToken {
    private val cancelled = AtomicBoolean(false)

    fun cancel() { cancelled.set(true) }
    fun isCancelled(): Boolean = cancelled.get()
    fun throwIfCancelled() {
        if (isCancelled()) throw CancellationException("Execution cancelled")
    }

    companion object {
        val NONE: CancellationToken = CancellationToken()
    }
}
