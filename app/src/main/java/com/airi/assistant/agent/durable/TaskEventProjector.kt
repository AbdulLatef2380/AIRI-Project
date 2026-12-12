package com.airi.assistant.agent.durable

import com.airi.assistant.core.AgentEvent
import com.airi.assistant.core.CanonicalTaskEvent
import com.airi.assistant.core.UserEvidenceEntry
import com.airi.assistant.data.run.AgentRunStore
import kotlinx.coroutines.CancellationException

/**
 * Moves committed canonical events into AgentRunDatabase. The latter is only a disposable read model;
 * no operation here participates in the AiriDatabase transaction.
 */
class TaskEventProjector(
    private val repository: TaskEventRepository,
    /** Fault injection for the crash window after read-model commit and before outbox acknowledgement. */
    private val afterProjectionBeforeAck: (() -> Unit)? = null,
) {
    /**
     * Builds the user-safe evidence record. Developer diagnostics never enter this
     * projection; callers that need provider/model/retry data must use the internal
     * diagnostics path explicitly.
     */
    fun userEvidence(event: CanonicalTaskEvent): UserEvidenceEntry? =
        UserEvidenceEntry.from(event)

    /** Compatibility trace path: it deliberately accepts only unscoped legacy events. */
    suspend fun project(event: AgentEvent) {
        if (event.taskId == null) AgentRunStore.recordLiveEvent(event)
    }

    /** Project one accepted event by replaying its ordered journal prefix first. */
    suspend fun projectCanonical(event: CanonicalTaskEvent): Boolean = try {
        val taskId = requireNotNull(event.taskId) { "Canonical projection requires taskId" }
        replayTask(taskId)
        val sequence = requireNotNull(event.sequence) { "Canonical projection requires DB sequence" }
        val current = AgentRunStore.projectionCursor(taskId)?.lastSequence ?: 0L
        if (current < sequence) {
            recordFailure(event.eventId)
            false
        } else {
            repository.markProjectionDispatched(event.eventId)
            true
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: ProjectionReplayFailure) {
        recordFailure(failure.eventId)
        false
    } catch (_: Exception) {
        recordFailure(event.eventId)
        false
    }

    /** Drains retryable commands. A crash after projection but before ack is idempotent. */
    suspend fun drainPending(limit: Int = TaskEventRepository.DEFAULT_PAGE_SIZE): Int {
        var completed = 0
        val commands = repository.pendingProjectionOutbox(limit = limit)
        for (command in commands) {
            try {
                val event = repository.canonicalEvent(command.eventId)
                    ?: error("canonical_event_missing")
                replayTask(command.taskId)
                val sequence = requireNotNull(event.sequence)
                val current = AgentRunStore.projectionCursor(command.taskId)?.lastSequence ?: 0L
                if (current >= sequence) {
                    repository.markProjectionDispatched(command.eventId)
                    completed++
                } else {
                    recordFailure(command.eventId, command.attemptCount)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ProjectionReplayFailure) {
                recordFailure(failure.eventId, command.attemptCount)
            } catch (_: Exception) {
                recordFailure(command.eventId, command.attemptCount)
            }
        }
        return completed
    }

    /** Replays the journal after its per-task cursor, in stable sequence/eventId order. */
    suspend fun replayTask(taskId: String, pageSize: Int = TaskEventRepository.DEFAULT_PAGE_SIZE): Int {
        var cursor = AgentRunStore.projectionCursor(taskId)?.let { TaskEventCursor(it.lastSequence, it.lastEventId) }
        var projected = 0
        val safePageSize = pageSize.coerceIn(1, TaskEventRepository.MAX_PAGE_SIZE)
        while (true) {
            val page = repository.pageTask(taskId, cursor, safePageSize)
            if (page.events.isEmpty()) break
            for (event in page.events) {
                try {
                    repository.ensureProjectionOutbox(event)
                    AgentRunStore.projectCanonicalEvent(event)
                    afterProjectionBeforeAck?.invoke()
                    repository.markProjectionDispatched(event.eventId)
                    projected++
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    throw ProjectionReplayFailure(event.eventId)
                }
            }
            val next = page.nextCursor ?: break
            // A short page is not an end-of-journal signal: pageTask always returns
            // its last row as a cursor, so stopping on page size can leave later
            // canonical events unprojected and make rebuilds page-size dependent.
            if (next == cursor) break
            cursor = next
        }
        return projected
    }

    /** Deletes derived rows and reconstructs them from canonical history, never task data. */
    suspend fun rebuildTask(taskId: String): Int {
        AgentRunStore.clearCanonicalProjection(taskId)
        return replayTask(taskId)
    }

    /** Startup reconciliation reconstructs all projections then retries pending outbox commands. */
    suspend fun rebuildAll() {
        for (taskId in repository.canonicalTaskIds()) {
            try {
                rebuildTask(taskId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ProjectionReplayFailure) {
                recordFailure(failure.eventId)
            } catch (_: Exception) {
                // The canonical journal and pending projection outbox remain the recovery source.
            }
        }
        drainPending()
    }

    private fun recordFailure(eventId: String, previousAttempts: Int? = null) {
        val attempts = (previousAttempts ?: repository.projectionOutbox(eventId)?.attemptCount ?: 0)
            .coerceAtMost(20)
        val exponent = attempts.coerceIn(0, 10)
        val delayMs = (BASE_RETRY_MS * (1L shl exponent)).coerceAtMost(MAX_RETRY_MS)
        val now = System.currentTimeMillis()
        repository.recordProjectionFailure(
            eventId = eventId,
            nowMs = now,
            nextAttemptAtMs = now + delayMs,
            safeErrorCode = SAFE_PROJECTION_ERROR,
        )
    }

    private class ProjectionReplayFailure(val eventId: String) : RuntimeException("canonical_projection_failed")

    companion object {
        private const val BASE_RETRY_MS = 1_000L
        private const val MAX_RETRY_MS = 6 * 60 * 60 * 1_000L
        private const val SAFE_PROJECTION_ERROR = "agent_run_projection_failed"
    }
}
