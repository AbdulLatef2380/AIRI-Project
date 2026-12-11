package com.airi.assistant.agent.durable

import java.util.UUID

/**
 * Durable description of one side effect that stopped before it was invoked.
 *
 * A continuation is deliberately narrower than a task checkpoint: it binds one
 * approval to one task/run/step and contains only a bounded, non-secret
 * connector request. Credentials, binary payloads, and opaque callbacks are
 * never persisted here. This lets a newly-created process resume the exact
 * approved operation without re-planning the enclosing task or replaying an
 * already-executed side effect.
 */
data class ApprovalContinuation(
    val id: String = UUID.randomUUID().toString(),
    val approvalId: String,
    val taskId: String = "",
    val missionId: String = "",
    val projectId: String? = null,
    val runId: String,
    val stepId: String,
    /** Canonical run identity; runId is retained for legacy persisted records. */
    val taskRunId: String = runId,
    /** Aggregate version at the approval boundary. */
    val stateVersion: Long = -1L,
    /** Present only for a connector side effect. */
    val invocation: ResumableConnectorInvocation? = null,
    /** Present only for a local managed-project text revision. */
    val projectFileWrite: ResumableProjectFileWrite? = null,
    /** Present only for one local CalendarContract event creation. */
    val calendarCreate: ResumableCalendarCreate? = null,
    /** Present only for one approved device/accessibility action. */
    val deviceAction: ResumableDeviceAction? = null,
    /** Present only for terminal execution gated after external content. */
    val terminalAction: ResumableTerminalAction? = null,
    /** Present only for file writes gated after external content. */
    val fileWrite: ResumableFileWrite? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long,
    val status: ApprovalContinuationStatus = ApprovalContinuationStatus.PENDING,
    val claimedAtMs: Long = -1L,
    val finishedAtMs: Long = -1L,
    val outcome: String = ""
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = expiresAtMs <= nowMs

    /** Exactly one typed invocation is required; hybrid descriptors fail closed. */
    fun isSafeToPersist(): Boolean = when {
        invocation != null && projectFileWrite == null && calendarCreate == null && deviceAction == null && terminalAction == null && fileWrite == null -> invocation.isSafeToPersist()
        invocation == null && projectFileWrite != null && calendarCreate == null && deviceAction == null && terminalAction == null && fileWrite == null -> projectFileWrite.isSafeToPersist()
        invocation == null && projectFileWrite == null && calendarCreate != null && deviceAction == null && terminalAction == null && fileWrite == null -> calendarCreate.isSafeToPersist()
        invocation == null && projectFileWrite == null && calendarCreate == null && deviceAction != null && terminalAction == null && fileWrite == null -> deviceAction.isSafeToPersist()
        invocation == null && projectFileWrite == null && calendarCreate == null && deviceAction == null && terminalAction != null && fileWrite == null -> terminalAction.isSafeToPersist()
        invocation == null && projectFileWrite == null && calendarCreate == null && deviceAction == null && terminalAction == null && fileWrite != null -> fileWrite.isSafeToPersist()
        else -> false
    }

    /**
     * A continuation is executable only once. `CLAIMED` is persisted before any
     * connector call, so a second UI click, retry loop, or stale callback cannot
     * invoke the same external side effect a second time.
     */
    fun claim(nowMs: Long = System.currentTimeMillis()): ApprovalContinuation? = when {
        status != ApprovalContinuationStatus.PENDING -> null
        isExpired(nowMs) -> null
        else -> copy(status = ApprovalContinuationStatus.CLAIMED, claimedAtMs = nowMs)
    }

    fun complete(outcome: String, nowMs: Long = System.currentTimeMillis()): ApprovalContinuation? =
        if (status == ApprovalContinuationStatus.CLAIMED) {
            copy(
                status = ApprovalContinuationStatus.COMPLETED,
                finishedAtMs = nowMs,
                outcome = safeOutcome(outcome)
            )
        } else {
            null
        }

    fun fail(reason: String, nowMs: Long = System.currentTimeMillis()): ApprovalContinuation? =
        if (status == ApprovalContinuationStatus.CLAIMED) {
            copy(
                status = ApprovalContinuationStatus.FAILED,
                finishedAtMs = nowMs,
                outcome = safeOutcome(reason)
            )
        } else {
            null
        }

    fun reject(reason: String, nowMs: Long = System.currentTimeMillis()): ApprovalContinuation =
        if (status == ApprovalContinuationStatus.PENDING) {
            copy(
                status = if (isExpired(nowMs)) ApprovalContinuationStatus.EXPIRED else ApprovalContinuationStatus.REJECTED,
                finishedAtMs = nowMs,
                outcome = safeOutcome(reason)
            )
        } else {
            this
        }

    private fun safeOutcome(value: String): String =
        value.replace(Regex("\\s+"), " ").trim().take(MAX_OUTCOME_CHARS)

    private companion object {
        const val MAX_OUTCOME_CHARS = 480
    }
}

enum class ApprovalContinuationStatus {
    PENDING,
    CLAIMED,
    COMPLETED,
    FAILED,
    REJECTED,
    EXPIRED
}

/**
 * ID-and-hash-only description of one approved write to a managed project text
 * file. Candidate bytes, source paths, backups, credentials, and user text stay
 * in private editor storage and are never placed in a durable continuation.
 */
data class ResumableProjectFileWrite(
    val proposalId: String,
    val targetFileId: String,
    val baseContentHash: String,
    val candidateContentHash: String,
    val idempotencyKey: String
) {
    fun isSafeToPersist(): Boolean =
        proposalId.matches(SAFE_ID) &&
            targetFileId.matches(SAFE_ID) &&
            idempotencyKey.matches(SAFE_ID) &&
            baseContentHash.matches(SHA256) &&
            candidateContentHash.matches(SHA256)

    private companion object {
        val SAFE_ID = Regex("^[A-Za-z0-9._-]{1,128}$")
        val SHA256 = Regex("^[a-f0-9]{64}$")
    }
}

/**
 * ID-and-hash-only description of one approved local calendar event. The title,
 * start instant, duration, session data, and provider response remain in private
 * proposal storage; task JSON retains only integrity hashes and a fixed local
 * calendar-selection policy.
 */
data class ResumableCalendarCreate(
    val proposalId: String,
    val titleHash: String,
    val scheduleHash: String,
    val calendarPolicy: String,
    val idempotencyKey: String
) {
    fun isSafeToPersist(): Boolean =
        proposalId.matches(SAFE_ID) &&
            titleHash.matches(SHA256) &&
            scheduleHash.matches(SHA256) &&
            calendarPolicy == PRIMARY_OR_FIRST &&
            idempotencyKey.matches(SAFE_ID)

    private companion object {
        const val PRIMARY_OR_FIRST = "PRIMARY_OR_FIRST"
        val SAFE_ID = Regex("^[A-Za-z0-9._-]{1,128}$")
        val SHA256 = Regex("^[a-f0-9]{64}$")
    }
}

/**
 * Hash-only description of one device/accessibility action awaiting approval.
 * Raw typed text, node labels, screenshots, credentials, and opaque Android
 * objects are intentionally excluded from durable task JSON.
 */
data class ResumableDeviceAction(
    val toolName: String,
    val packageName: String,
    val targetFingerprint: String,
    val argumentsHash: String,
    val idempotencyKey: String,
) {
    fun isSafeToPersist(): Boolean =
        toolName.matches(SAFE_TOKEN) &&
            packageName.matches(SAFE_PACKAGE) &&
            targetFingerprint.matches(SHA256) &&
            argumentsHash.matches(SHA256) &&
            idempotencyKey.matches(SAFE_TOKEN)

    private companion object {
        val SAFE_TOKEN = Regex("^[A-Za-z0-9._:-]{1,128}$")
        val SAFE_PACKAGE = Regex("^[A-Za-z0-9._-]{1,255}$")
        val SHA256 = Regex("^[a-f0-9]{64}$")
    }
}

/** Hash-only description of a terminal command; the raw command stays in SecurePrefs. */
data class ResumableTerminalAction(
    val toolName: String,
    val commandHash: String,
    val idempotencyKey: String,
) {
    fun isSafeToPersist(): Boolean =
        toolName == "terminal_execute" && commandHash.matches(SHA256) && idempotencyKey.matches(SAFE_TOKEN)

    private companion object {
        val SAFE_TOKEN = Regex("^[A-Za-z0-9._:-]{1,128}$")
        val SHA256 = Regex("^[a-f0-9]{64}$")
    }
}

/** Hash-only description of a file write; filename/content stay in SecurePrefs. */
data class ResumableFileWrite(
    val toolName: String,
    val filenameHash: String,
    val contentHash: String,
    val overwrite: Boolean,
    val idempotencyKey: String,
) {
    fun isSafeToPersist(): Boolean =
        toolName == "write_file" && filenameHash.matches(SHA256) &&
            contentHash.matches(SHA256) && idempotencyKey.matches(SAFE_TOKEN)

    private companion object {
        val SAFE_TOKEN = Regex("^[A-Za-z0-9._:-]{1,128}$")
        val SHA256 = Regex("^[a-f0-9]{64}$")
    }
}

/**
 * Replayable connector input kept only while awaiting one explicit approval.
 *
 * It intentionally excludes `binary`, credentials, authorization headers, and
 * arbitrary object callbacks. The caller must reject any user payload that
 * resembles a credential instead of silently storing it in durable JSON.
 */
data class ResumableConnectorInvocation(
    val connectorId: String,
    val action: String,
    val text: String = "",
    val params: Map<String, String> = emptyMap(),
    val idempotencyKey: String,
    /** Stable declared action identity; null legacy records cannot be resumed. */
    val authorizationActionId: String? = null,
) {
    fun isSafeToPersist(): Boolean {
        if (connectorId.isBlank() || action.isBlank() || idempotencyKey.isBlank()) return false
        if (authorizationActionId != null && authorizationActionId.isBlank()) return false
        if (text.length > MAX_TEXT_CHARS || params.size > MAX_PARAM_COUNT) return false
        return !looksSensitive(text) && params.all { (key, value) ->
            key.length <= MAX_PARAM_KEY_CHARS &&
                value.length <= MAX_PARAM_VALUE_CHARS &&
                !looksSensitive(key) &&
                !looksSensitive(value)
        }
    }

    private fun looksSensitive(value: String): Boolean = SENSITIVE_VALUE.containsMatchIn(value)

    private companion object {
        const val MAX_TEXT_CHARS = 8_192
        const val MAX_PARAM_COUNT = 32
        const val MAX_PARAM_KEY_CHARS = 80
        const val MAX_PARAM_VALUE_CHARS = 4_096
        val SENSITIVE_VALUE = Regex(
            "(?i)(api[_ -]?key|authorization|bearer\\s+[a-z0-9._-]{8,}|password|secret|token\\s*[:=])"
        )
    }
}
