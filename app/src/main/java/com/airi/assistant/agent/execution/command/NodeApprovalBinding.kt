package com.airi.assistant.agent.execution.command

import java.security.MessageDigest

/**
 * Binds a user's approval to the specific UI element it was requested for (audit 10.3).
 *
 * Before: `userApproved = true` lifted the label check for whatever element matched the target text at
 * click time, so a screen that changed between the approval prompt and the tap (a different "Send" or
 * "Delete" button) was clicked on the old approval.
 *
 * Now the first, unapproved attempt records a fingerprint of the element that triggered the
 * confirmation (package, view id, visible text and description, class). The approved retry is accepted
 * only if the element it is about to click has the same fingerprint and the approval is still fresh.
 * The record is one-shot: it is consumed by the click it approved. Pure Kotlin so it is JVM-testable.
 */
object NodeApprovalBinding {

    const val TTL_MS = 120_000L

    enum class Verdict {
        /** The approved element is the one now selected. */
        MATCH,
        /** An approval was requested for a different element, or it expired: ask again. */
        MISMATCH,
        /** No confirmation was recorded here (approval came from another gate): keep the old behaviour. */
        NO_RECORD,
    }

    private var pendingFingerprint: String? = null
    private var pendingAtMs: Long = 0L
    private val lock = Any()

    fun fingerprint(
        packageName: String?,
        viewId: String?,
        text: String?,
        description: String?,
        className: String?,
    ): String {
        val canonical = listOf(packageName, viewId, text, description, className)
            .joinToString("\u0001") { it.orEmpty().trim().lowercase() }
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /** Called when a confirmation is requested for the element with this fingerprint. */
    fun remember(fingerprint: String, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        pendingFingerprint = fingerprint
        pendingAtMs = nowMs
    }

    /** Checks an approved click against the recorded request; a match consumes the record. */
    fun verify(fingerprint: String, nowMs: Long = System.currentTimeMillis()): Verdict = synchronized(lock) {
        val recorded = pendingFingerprint ?: return Verdict.NO_RECORD
        if (nowMs - pendingAtMs > TTL_MS) {
            pendingFingerprint = null
            return Verdict.MISMATCH
        }
        if (recorded != fingerprint) return Verdict.MISMATCH
        pendingFingerprint = null
        Verdict.MATCH
    }

    fun clear() = synchronized(lock) { pendingFingerprint = null }
}
