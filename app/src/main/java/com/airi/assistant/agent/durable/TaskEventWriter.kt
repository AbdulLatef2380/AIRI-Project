package com.airi.assistant.agent.durable

import com.airi.assistant.core.CanonicalEventMapper
import com.airi.assistant.core.CanonicalMapping
import com.airi.assistant.core.CanonicalTaskEvent
import com.airi.assistant.core.AgentEvent
import com.airi.assistant.execution.privacy.PrivacyGuard

/**
 * Canonical event boundary. Every durable event enters AiriDatabase through this class.
 * Live delivery remains bounded and independent; governing events are never dropped here.
 */
class TaskEventWriter(
    private val repository: TaskEventRepository,
    val metrics: TaskEventWriteMetrics = TaskEventWriteMetrics.shared,
) {
    sealed interface WriteResult {
        data class Inserted(val event: CanonicalTaskEvent) : WriteResult
        data class Duplicate(val event: CanonicalTaskEvent) : WriteResult
        data class Rejected(val eventId: String?, val reason: String) : WriteResult
    }

    fun append(event: CanonicalTaskEvent): WriteResult = record(appendChecked(event))

    private fun record(result: WriteResult): WriteResult {
        when (result) {
            is WriteResult.Inserted -> metrics.record("inserted")
            is WriteResult.Duplicate -> metrics.record("duplicate")
            is WriteResult.Rejected -> metrics.rejected(result.reason, result.eventId)
        }
        return result
    }

    private fun appendChecked(event: CanonicalTaskEvent): WriteResult {
        val violations = event.validate(requireScopeFields = true)
        if (violations.isNotEmpty()) return WriteResult.Rejected(event.eventId, "invalid:${violations.joinToString()}")
        val taskId = event.taskId ?: return WriteResult.Rejected(event.eventId, "missing_task_id")
        if (!repository.taskExists(taskId)) return WriteResult.Rejected(event.eventId, "unknown_task_id")
        val safe = redact(event)
        return when (val result = repository.append(safe, transitionStatus(safe))) {
            is TaskEventRepository.AppendResult.Inserted -> WriteResult.Inserted(result.event)
            is TaskEventRepository.AppendResult.Duplicate -> WriteResult.Duplicate(result.event)
            is TaskEventRepository.AppendResult.Conflict -> WriteResult.Rejected(result.eventId, "event_id_conflict")
            is TaskEventRepository.AppendResult.InvalidParent -> WriteResult.Rejected(result.eventId, "invalid_parent_reference")
        }
    }

    fun append(event: AgentEvent): WriteResult = when (
        val mapped = CanonicalEventMapper.fromAgentEvent(event)
    ) {
        is CanonicalMapping.Mapped -> append(mapped.event)
        is CanonicalMapping.Rejected -> record(WriteResult.Rejected(mapped.sourceEventId, "mapping_rejected:${mapped.eventViolations.joinToString()}"))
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
        payloadPreview = event.payloadPreview?.let { PrivacyGuard.redactForStorage(it, CanonicalTaskEvent.MAX_PAYLOAD_PREVIEW_CHARS) },
        payloadRef = event.payloadRef?.let(::safeReference),
        parentId = event.parentId?.let(::safeIdentifier),
        actionId = event.actionId?.let(::safeIdentifier),
    )

    private fun safeIdentifier(value: String): String = value.trim().take(256)

    private fun safeReference(value: String): String? {
        val normalized = value.trim()
        return normalized.takeIf { it.length <= CanonicalTaskEvent.MAX_PAYLOAD_REF_CHARS &&
            it.matches(Regex("[A-Za-z0-9_.:-]+")) }
    }

    companion object {
    }
}
