package com.airi.assistant.core

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the person asks of a run from the AIRI Computer. In memory only. */
object RunControl {
    private val _pending = MutableStateFlow<Map<String, List<String>>>(emptyMap())

    /** Guidance not yet read by the run, per execution. */
    val pending = _pending.asStateFlow()

    /** Messages the chat should send as a new turn. */
    val followUps = MutableSharedFlow<String>(extraBufferCapacity = 4)

    fun steer(executionId: String, text: String) {
        val clean = text.trim().take(2_000)
        if (executionId.isBlank() || clean.isEmpty()) return
        _pending.update { it + (executionId to (it[executionId].orEmpty() + clean)) }
    }

    /** Takes the waiting guidance; each message is delivered once. */
    @Synchronized
    fun drain(executionId: String): List<String> {
        val taken = _pending.value[executionId].orEmpty()
        if (taken.isNotEmpty()) _pending.update { it + (executionId to it[executionId].orEmpty().drop(taken.size)) }
        return taken
    }
}
