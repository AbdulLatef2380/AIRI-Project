package com.airi.assistant.execution

import kotlinx.coroutines.CancellationException

/** Explicit cooperative cancellation signal shared by request, stream, and tool layers. */
class CancellationToken {
    private val lock = Any()
    private val listeners = LinkedHashMap<Long, () -> Unit>()
    private var nextListenerId = 0L

    @Volatile
    private var cancelled = false

    /**
     * Marks this token cancelled and synchronously notifies current listeners once.
     * Listener failures are isolated so one consumer cannot prevent other cleanup.
     */
    fun cancel() {
        val callbacks = synchronized(lock) {
            if (cancelled) return
            cancelled = true
            listeners.values.toList().also { listeners.clear() }
        }
        callbacks.forEach { callback -> runCatching(callback) }
    }

    fun isCancelled(): Boolean = cancelled

    fun throwIfCancelled() {
        if (isCancelled()) throw CancellationException("Execution cancelled")
    }

    /**
     * Registers a callback for cancellation. If already cancelled, [listener] runs
     * immediately. Closing the returned handle unregisters it when still pending.
     */
    fun invokeOnCancellation(listener: () -> Unit): AutoCloseable {
        val listenerId = synchronized(lock) {
            if (cancelled) null else (++nextListenerId).also { listeners[it] = listener }
        }
        if (listenerId == null) {
            runCatching(listener)
            return AutoCloseable { }
        }
        return AutoCloseable {
            synchronized(lock) { listeners.remove(listenerId) }
            Unit
        }
    }

    /**
     * Runs a short, non-suspending operation only if cancellation has not won the
     * race. The action and transition to cancelled are serialized by this token.
     */
    internal fun runIfActive(action: () -> Unit): Boolean = synchronized(lock) {
        if (cancelled) false else {
            action()
            true
        }
    }

    companion object {
        val NONE: CancellationToken = CancellationToken()
    }
}
