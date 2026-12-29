package com.airi.assistant.data.run

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.core.AgentEvent
import com.airi.assistant.core.CanonicalEventType
import com.airi.assistant.core.CanonicalTaskEvent
import com.airi.assistant.core.ExecutionTraceKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData

/** Derived read model only. The canonical task journal lives in AiriDatabase. */
object AgentRunStore {
    /** Retention of the compatibility run store; canonical history can be replayed after pruning. */
    const val MAX_RUNS = 200
    private const val DEFAULT_PAGE_SIZE = 100
    private const val MAX_PAGE_SIZE = 500

    @Volatile private var database: AgentRunDatabase? = null
    private val writeMutex = Mutex()

    fun init(context: Context) {
        if (database != null) return
        synchronized(this) {
            if (database == null) {
                database = Room.databaseBuilder(
                    context.applicationContext, AgentRunDatabase::class.java, "airi_agent_runs.db",
                )
                    .addMigrations(
                        AgentRunDatabase.MIGRATION_1_2,
                        AgentRunDatabase.MIGRATION_2_3,
                        AgentRunDatabase.MIGRATION_3_4,
                    )
                    // This database contains derived data only; the canonical journal is recoverable.
                    .fallbackToDestructiveMigration(true)
                    .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                    .addCallback(com.airi.assistant.memory.SqlitePragmas)
                    .build()
            }
        }
    }

    private fun dao(): AgentRunDao = checkNotNull(database) { "AgentRunStore.init was not called" }.runDao()

    /** Test-only database seam; production always initializes the named persistent database. */
    internal fun attachDatabaseForTests(testDatabase: AgentRunDatabase?) {
        database = testDatabase
    }

    /** Compatibility import for finalized traces that predate task-scoped canonical events. */
    suspend fun record(
        trace: AgentTrace,
        previewCap: Int = AgentRunMapper.DEFAULT_PREVIEW_CAP,
        keep: Int = MAX_RUNS,
    ) {
        // Task-scoped history is exclusively rebuilt from AiriDatabase; the archive remains a
        // compatibility source but must not create an independent duplicate read-model timeline.
        if (trace.timeline.any { it.taskId != null }) return
        dao().replaceRun(AgentRunMapper.toRun(trace, previewCap), AgentRunMapper.toEvents(trace, previewCap))
        dao().pruneTo(keep.coerceIn(1, MAX_RUNS))
    }

    /** Legacy non-task events remain readable; task-scoped events must use [projectCanonicalEvent]. */
    suspend fun recordLiveEvent(event: AgentEvent, previewCap: Int = AgentRunMapper.DEFAULT_PREVIEW_CAP) {
        if (event.taskId != null || event.executionId.isBlank() || event.type == AgentEvent.Type.MODEL_TURN) return
        writeMutex.withLock {
            val store = database ?: return
            val runDao = store.runDao()
            val runId = AgentRunMapper.traceIdForExecution(event.executionId)
            val existing = runDao.observeRun(runId).first()
            if (existing != null && existing.status in TERMINAL_STATUSES) return
            val incoming = AgentRunMapper.liveRun(event)
            val run = existing?.let {
                incoming.copy(
                    title = it.title.ifBlank { incoming.title },
                    startedAtMs = minOf(it.startedAtMs, incoming.startedAtMs),
                    endedAtMs = incoming.endedAtMs ?: it.endedAtMs,
                    status = incoming.status,
                    model = it.model,
                    provider = it.provider,
                    request = it.request,
                    answer = it.answer,
                )
            } ?: incoming
            runDao.upsertRun(run)
            runDao.insertEvent(AgentRunMapper.toEvent(event, previewCap))
        }
    }

    /**
     * Idempotent read-model projection. Event insertion, run summary and cursor advancement are one
     * AgentRunDatabase transaction; replay after a crash either commits all three or none.
     */
    suspend fun projectCanonicalEvent(event: CanonicalTaskEvent): Boolean = writeMutex.withLock {
        val taskId = requireNotNull(event.taskId) { "Canonical projection requires taskId" }
        val sequence = requireNotNull(event.sequence) { "Canonical projection requires DB sequence" }
        val runDao = checkNotNull(database) { "AgentRunStore.init was not called" }.runDao()
        val runId = canonicalRunId(taskId, event.taskRunId)
        val status = canonicalStatus(event.eventType)
        val terminal = status in TERMINAL_STATUSES
        val preview = event.payloadPreview.orEmpty().take(AgentRunMapper.DEFAULT_PREVIEW_CAP)
        val now = event.occurredAt
        val category = when (CanonicalEventType.namespaceOf(event.eventType)) {
            CanonicalEventType.NS_MODEL -> "MODEL"
            CanonicalEventType.NS_GENUI -> "GENUI"
            else -> "SYSTEM"
        }
        runDao.applyCanonicalProjection(
            run = AgentRunEntity(
                id = runId,
                title = preview.ifBlank { event.eventType }.take(200),
                status = status,
                startedAtMs = now,
                endedAtMs = now.takeIf { terminal },
                executionId = event.executionId.orEmpty(),
                sessionId = "",
                messageId = event.messageId,
                canonicalTaskId = taskId,
                taskRunId = event.taskRunId,
                lastCanonicalSequence = sequence,
            ),
            event = AgentRunEventEntity(
                eventId = event.eventId,
                runId = runId,
                sequence = sequence,
                timestampMs = now,
                parentId = event.parentId,
                actionId = event.actionId,
                category = category,
                type = event.eventType,
                title = preview.ifBlank { event.eventType }.take(AgentRunMapper.DEFAULT_PREVIEW_CAP),
                status = status,
                outputPreview = preview,
                taskId = taskId,
                taskRunId = event.taskRunId,
            ),
            cursor = AgentRunProjectionCursorEntity(
                taskId = taskId,
                lastSequence = sequence,
                lastEventId = event.eventId,
                updatedAtMs = event.recordedAt,
            ),
        )
    }

    suspend fun projectionCursor(taskId: String): AgentRunProjectionCursorEntity? =
        database?.runDao()?.projectionCursor(taskId)

    suspend fun clearCanonicalProjection(taskId: String) = writeMutex.withLock {
        checkNotNull(database) { "AgentRunStore.init was not called" }.runDao().clearCanonicalProjection(taskId)
    }

    fun pageCanonicalEvents(
        taskId: String,
        after: AgentRunPageCursor? = null,
        limit: Int = DEFAULT_PAGE_SIZE,
    ): List<AgentRunEventEntity> = dao().pageEventsByTask(
        taskId, after?.sequence ?: 0L, after?.eventId.orEmpty(), limit.coerceIn(1, MAX_PAGE_SIZE),
    )

    fun pageCanonicalRunEvents(
        taskId: String,
        taskRunId: String,
        after: AgentRunPageCursor? = null,
        limit: Int = DEFAULT_PAGE_SIZE,
    ): List<AgentRunEventEntity> = dao().pageEventsByTaskRun(
        taskId, taskRunId, after?.sequence ?: 0L, after?.eventId.orEmpty(), limit.coerceIn(1, MAX_PAGE_SIZE),
    )

    fun pageCanonicalEventsByType(
        taskId: String,
        eventType: String,
        after: AgentRunPageCursor? = null,
        limit: Int = DEFAULT_PAGE_SIZE,
    ): List<AgentRunEventEntity> = dao().pageEventsByType(
        taskId, eventType, after?.sequence ?: 0L, after?.eventId.orEmpty(), limit.coerceIn(1, MAX_PAGE_SIZE),
    )

    /** Time range is half-open [fromInclusive, toExclusive] and cursor ordered. */
    fun pageCanonicalEventsByTime(
        taskId: String,
        fromInclusive: Long,
        toExclusive: Long,
        after: AgentRunPageCursor? = null,
        limit: Int = DEFAULT_PAGE_SIZE,
    ): List<AgentRunEventEntity> {
        require(fromInclusive >= 0L && toExclusive >= fromInclusive) { "Invalid event time range" }
        return dao().pageEventsByTime(
            taskId, fromInclusive, toExclusive, after?.sequence ?: 0L, after?.eventId.orEmpty(),
            limit.coerceIn(1, MAX_PAGE_SIZE),
        )
    }

    fun observeRuns(): Flow<List<AgentRunEntity>> = dao().observeRuns()

    /** Same as [observeRuns] but empty, not a crash, when the store was never initialised. */
    fun observeRunsOrEmpty(): Flow<List<AgentRunEntity>> =
        database?.runDao()?.observeRuns() ?: kotlinx.coroutines.flow.flowOf(emptyList())

    /** Searches indexed run/event metadata; event bodies are loaded only for matching runs. */
    suspend fun searchRuns(query: String): List<AgentRunEntity> =
        database?.runDao()?.searchRuns(query.trim()).orEmpty()

    fun observeEvents(runId: String): Flow<List<AgentRunEventEntity>> = dao().observeEvents(runId)

    suspend fun loadTrace(id: String): AgentTrace? {
        val runDao = database?.runDao() ?: return null
        val run = runDao.observeRun(id).first() ?: return null
        return AgentRunRebuilder.toTrace(run, runDao.observeEvents(id).first())
    }

    /** Loads only the bounded run header; event bodies are fetched through [pagingEvents]. */
    suspend fun loadTraceHeader(id: String): AgentTrace? {
        val runDao = database?.runDao() ?: return null
        val run = runDao.observeRun(id).first() ?: return null
        return AgentRunRebuilder.toTrace(run, emptyList())
    }

    /** Historical events are paged from Room and never materialized as one 10,000-row list. */
    fun pagingEvents(runId: String, pageSize: Int = DEFAULT_PAGE_SIZE): Flow<PagingData<AgentRunEventEntity>> {
        val current = database ?: return kotlinx.coroutines.flow.flowOf(PagingData.empty())
        return Pager(PagingConfig(pageSize = pageSize.coerceIn(20, MAX_PAGE_SIZE), enablePlaceholders = false)) {
            current.runDao().pageEvents(runId)
        }.flow
    }

    suspend fun deleteIfReady(id: String) { database?.runDao()?.deleteRun(id) }
    suspend fun clearIfReady() { database?.runDao()?.clearAll() }
    suspend fun delete(id: String) = dao().deleteRun(id)
    suspend fun clear() = dao().clearAll()

    private fun canonicalRunId(taskId: String, taskRunId: String?): String =
        "canonical:$taskId:${taskRunId ?: "task"}"

    private fun canonicalStatus(eventType: String): String {
        val kind = CanonicalEventType.traceKindOrNull(eventType)
        return when (kind) {
            ExecutionTraceKind.EXECUTION_STARTED,
            ExecutionTraceKind.STEP_STARTED,
            ExecutionTraceKind.TOOL_STARTED,
            ExecutionTraceKind.PLANNING -> "RUNNING"
            ExecutionTraceKind.COMPLETED -> "COMPLETED"
            ExecutionTraceKind.FAILED, ExecutionTraceKind.TIMED_OUT -> "FAILED"
            ExecutionTraceKind.CANCELLED -> "CANCELLED"
            ExecutionTraceKind.WAITING_FOR_APPROVAL -> "WAITING_APPROVAL"
            else -> when (eventType.substringAfter('.')) {
                "execution_started", "run_started", "task_started" -> "RUNNING"
                "task_completed", "completed" -> "COMPLETED"
                "task_failed", "failed", "timed_out" -> "FAILED"
                "task_cancelled", "cancelled" -> "CANCELLED"
                "approval_waiting", "waiting_for_approval", "task_paused" -> "WAITING_APPROVAL"
                else -> "RECORDED"
            }
        }
    }

    private val TERMINAL_STATUSES = setOf("COMPLETED", "FAILED", "CANCELLED")
}
