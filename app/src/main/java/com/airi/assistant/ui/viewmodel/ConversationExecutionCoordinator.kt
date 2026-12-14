package com.airi.assistant.ui.viewmodel

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the command boundary for a conversation execution owner.
 *
 * The coordinator does not know Android, Compose, or StateFlow. It serializes
 * the lifecycle contract: dispatch/cancel are rejected after close, and
 * teardown is invoked exactly once. ChatViewModel remains the owner of the
 * visible state and supplies the execution adapter through callbacks.
 */
internal class ConversationExecutionCoordinator(
    private val execute: (Command) -> Boolean,
    private val cancelExecution: (clearQueuedRequest: Boolean) -> Unit,
    private val teardown: () -> Unit,
) {
	data class Command(
		val input: String,
		val cloudAttachmentConsent: Boolean,
		val onAccepted: () -> Unit = {},
		val onRejected: () -> Unit = {},
	)

    private val closed = AtomicBoolean(false)
    private val lifecycleLock = Any()

    fun dispatch(command: Command): Boolean {
        return synchronized(lifecycleLock) {
            if (closed.get()) {
                command.onRejected()
                false
            } else {
                try {
                    val accepted = execute(command)
                    if (accepted) command.onAccepted() else command.onRejected()
                    accepted
                } catch (failure: Throwable) {
                    command.onRejected()
                    throw failure
                }
            }
        }
    }

    fun cancel(clearQueuedRequest: Boolean): Boolean {
        return synchronized(lifecycleLock) {
            if (closed.get()) false else {
                cancelExecution(clearQueuedRequest)
                true
            }
        }
    }

    fun closeOnce() {
        synchronized(lifecycleLock) {
            if (closed.compareAndSet(false, true)) {
                teardown()
            }
        }
    }
}
