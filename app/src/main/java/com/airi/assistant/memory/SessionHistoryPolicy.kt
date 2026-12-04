package com.airi.assistant.memory

/** History is a transcript index, so an empty draft is never a history item. */
internal object SessionHistoryPolicy {
    fun isVisible(messageCount: Int): Boolean = messageCount > 0
}
