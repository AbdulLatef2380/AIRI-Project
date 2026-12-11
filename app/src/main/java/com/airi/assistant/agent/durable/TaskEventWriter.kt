package com.airi.assistant.agent.durable

import com.airi.assistant.core.CanonicalEventMapper
import com.airi.assistant.core.CanonicalMapping
import com.airi.assistant.core.CanonicalTaskEvent
import com.airi.assistant.core.AgentEvent

/**
 * Canonical event boundary. Every durable event enters AiriDatabase through this class.
 * Live delivery remains bounded and independent; governing events are never dropped here.
 */
class TaskEventWriter(private val repository: TaskEventRepository) {
    sealed interface WriteResult {
        data class Inserted(val event: CanonicalTaskEvent) : WriteResult
        data class Duplicate(val event: CanonicalTaskEvent) : WriteResult
        data class Rejected(val eventId: String?, val reason: String) : WriteResult
    }

    fun append(event: CanonicalTaskEvent): WriteResult {
        val violations = event.validate(requireScopeFields = true)
        if (violations.isNotEmpty()) return WriteResult.Rejected(event.eventId, "invalid:${violations.joinToString()}")
        val taskId = event.taskId ?: return WriteResult.Rejected(event.eventId, "missing_task_id")
        if (!repository.taskExists(taskId)) return WriteResult.Rejected(event.eventId, "unknown_task_id")
        val safe = redact(event)
        return when (val result = repository.append(safe, transitionStatus(safe))) {
            is TaskEventRepository.AppendResult.Inserted -> WriteResult.Inserted(result.event)
            is TaskEventRepository.AppendResult.Duplicate -> WriteResult.Duplicate(result.event)
            is TaskEventRepository.AppendResult.Conflict -> WriteResult.Rejected(result.eventId, "event_id_conflict")
        }
    }

    fun append(event: AgentEvent): WriteResult = when (
        val mapped = CanonicalEventMapper.fromAgentEvent(event)
    ) {
        is CanonicalMapping.Mapped -> append(mapped.event)
        is CanonicalMapping.Rejected -> WriteResult.Rejected(mapped.sourceEventId, "mapping_rejected:${mapped.eventViolations.joinToString()}")
    }

    private fun transitionStatus(event: CanonicalTaskEvent): String? = when (event.eventType.substringAfter('.')) {
            "execution_started", "run_started" -> "RUNNING"
            "task_paused", "approval_waiting", "waiting_for_approval" -> "PAUSED"
            "task_completed", "completed" -> "COMPLETED"
            "task_failed", "failed", "timed_out" -> "FAILED"
            "task_cancelled", "cancelled" -> "CANCELLED"
            else -> null
        }

    private fun redact(event: CanonicalTaskEvent): CanonicalTaskEvent = event.copy(
        payloadPreview = event.payloadPreview?.let(::safeText),
        payloadRef = event.payloadRef?.let(::safeIdentifier),
        parentId = event.parentId?.let(::safeIdentifier),
        actionId = event.actionId?.let(::safeIdentifier),
    )

    private fun safeText(value: String): String {
        val compact = value.replace(Regex("\\s+"), " ").trim().take(CanonicalTaskEvent.MAX_PAYLOAD_PREVIEW_CHARS)
        return if (SENSITIVE_PATTERN.containsMatchIn(compact)) "Sensitive detail redacted" else compact
    }

    private fun safeIdentifier(value: String): String = value.trim().take(256)

    companion object {
        private val SENSITIVE_PATTERN = Regex("(?i)(api[_ -]?key|password|secret|authorization|bearer\\s+[a-z0-9._-]+)")
    }
}
