package com.airi.assistant.connector.oauth

/**
 * Process-wide, once-only delivery of OAuth callback feedback.
 *
 * [com.airi.assistant.domain.event.EventBus] replays recent events to every new
 * subscriber, so a ViewModel created later (screen re-entry, rotation) would
 * otherwise show the same "connected"/"failed" message again. The first
 * subscriber to [claim] an event shows it; later subscribers and replays do not.
 * Events older than [maxAgeMs] are never shown: stale feedback is misleading.
 *
 * Holds only opaque event ids, never callback parameters.
 */
object OAuthCallbackFeedbackLedger {
    const val DEFAULT_MAX_AGE_MS = 120_000L
    private const val CAPACITY = 64

    private val delivered = LinkedHashSet<String>()

    @Synchronized
    fun claim(
        eventId: String,
        eventTimestampMs: Long,
        nowMs: Long,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
    ): Boolean {
        if (eventId.isBlank()) return false
        val age = nowMs - eventTimestampMs
        if (age < 0L || age > maxAgeMs) return false
        if (!delivered.add(eventId)) return false
        while (delivered.size > CAPACITY) delivered.remove(delivered.first())
        return true
    }

    @Synchronized
    internal fun resetForTest() = delivered.clear()
}
