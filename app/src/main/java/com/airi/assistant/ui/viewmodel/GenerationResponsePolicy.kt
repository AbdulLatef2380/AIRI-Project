package com.airi.assistant.ui.viewmodel

import com.airi.assistant.agent.loop.AgentLoop
import com.airi.assistant.execution.CompletionMetadata
import com.airi.assistant.execution.CompletionReason

/** Terminal classification for one user-visible generation. */
enum class GenerationResponseStatus {
    SUCCESS,
    INCOMPLETE,
    EMPTY_RESPONSE,
    CANCELLED,
    TIMEOUT,
    FAILURE,
}

object GenerationResponsePolicy {
    /** The semantic terminal state is authoritative; partial streamed text never upgrades a failure. */
    fun classify(terminalState: AgentLoop.TerminalState): GenerationResponseStatus = when (terminalState) {
        AgentLoop.TerminalState.SUCCESS -> GenerationResponseStatus.SUCCESS
        AgentLoop.TerminalState.INCOMPLETE -> GenerationResponseStatus.INCOMPLETE
        AgentLoop.TerminalState.NO_RESPONSE -> GenerationResponseStatus.EMPTY_RESPONSE
        AgentLoop.TerminalState.CANCELLED -> GenerationResponseStatus.CANCELLED
        AgentLoop.TerminalState.TIMEOUT -> GenerationResponseStatus.TIMEOUT
        // Budget exhaustion pauses the durable task; any streamed answer is still partial.
        AgentLoop.TerminalState.PAUSED_BUDGET -> GenerationResponseStatus.INCOMPLETE
        AgentLoop.TerminalState.FAILURE -> GenerationResponseStatus.FAILURE
    }

    /**
     * A provider may report a normal terminal callback while the payload still
     * contains an unclosed fenced artifact. Keep that distinction visible to
     * the UI instead of presenting a cut-off program as a finished answer.
     */
    fun classify(
        terminalState: AgentLoop.TerminalState,
        content: String,
        metadata: CompletionMetadata,
    ): GenerationResponseStatus {
        if (metadata.reason == CompletionReason.CONTENT_FILTER) return GenerationResponseStatus.FAILURE
        if (metadata.reason == CompletionReason.LENGTH_LIMIT || metadata.reason == CompletionReason.CONNECTION_LOST) {
            return if (content.isBlank()) GenerationResponseStatus.FAILURE else GenerationResponseStatus.INCOMPLETE
        }
        return classify(terminalState, content)
    }

    fun classify(terminalState: AgentLoop.TerminalState, content: String): GenerationResponseStatus {
        val base = classify(terminalState)
        return if (base == GenerationResponseStatus.SUCCESS && hasUnclosedFence(content)) {
            GenerationResponseStatus.INCOMPLETE
        } else base
    }

    fun hasUnclosedFence(content: String): Boolean =
        content.countOccurrences("```") % 2 == 1

    private fun String.countOccurrences(needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var index = 0
        while (true) {
            val found = indexOf(needle, index)
            if (found < 0) return count
            count++
            index = found + needle.length
        }
    }

    /** Preserve useful streamed content on failure/timeout without treating it as a completed answer. */
    fun shouldPersistIncompleteResponse(status: GenerationResponseStatus, content: String): Boolean =
        content.isNotBlank() && (status == GenerationResponseStatus.INCOMPLETE || status == GenerationResponseStatus.FAILURE || status == GenerationResponseStatus.TIMEOUT)

    /**
     * Report 1, item 28 (stage 25). Sending a new message while a reply is streaming
     * still interrupts it, but the text already shown is kept instead of vanishing.
     * An explicit Stop keeps its existing behaviour (nothing is saved), because it
     * carries no queued message.
     */
    fun shouldPersistInterruptedReply(interruptedByNewMessage: Boolean, content: String): Boolean =
        interruptedByNewMessage && content.isNotBlank()
}
