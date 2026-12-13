package com.airi.assistant.data.run

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.paging.PagingSource
import kotlinx.coroutines.flow.Flow

/**
 * Part 5 §6. A run is the persisted header of one agent execution; events are its timeline rows.
 * Large payloads (file bodies, command output) are never stored here: only [blobRef] ids that
 * point at files in the agent workspace, plus a capped preview.
 */
@Entity(
    tableName = "agent_run",
    indices = [
        Index("startedAtMs"),
        Index("status"),
        Index(value = ["canonicalTaskId"], name = "index_agent_run_canonicalTaskId"),
    ],
)
data class AgentRunEntity(
    @PrimaryKey val id: String,
    val title: String,
    /** RUNNING, WAITING_APPROVAL, COMPLETED, FAILED, CANCELLED. */
    val status: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val model: String? = null,
    val provider: String? = null,
    val fileCount: Int = 0,
    val commandCount: Int = 0,
    val toolCount: Int = 0,
    /** Requirement checklist as JSON, e.g. [{"text":"…","state":"DONE"}]. */
    val requirementsJson: String = "[]",
    /** Workspace file ids produced by the run, comma separated. */
    val fileRefs: String = "",
    val resultPreview: String = "",
    /**
     * Part 5 §6 (batch 8): the full request and final answer, capped at [AgentRunMapper.FULL_TEXT_CAP],
     * so a run read back from Room shows what was asked and answered instead of a title and a preview.
     * Empty on rows written before schema 2; readers then fall back to [title] and [resultPreview].
     */
    @ColumnInfo(defaultValue = "''") val request: String = "",
    @ColumnInfo(defaultValue = "''") val answer: String = "",
    val executionId: String = "",
    val sessionId: String = "",
    val messageId: Long? = null,
    val canonicalTaskId: String? = null,
    val taskRunId: String? = null,
    val lastCanonicalSequence: Long = 0L,
)

@Entity(
    tableName = "agent_run_event",
    foreignKeys = [ForeignKey(
        entity = AgentRunEntity::class,
        parentColumns = ["id"],
        childColumns = ["runId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [
        Index("runId", "sequence"),
        Index("parentId"),
        Index(value = ["taskId", "sequence", "eventId"], name = "index_agent_run_event_taskId_sequence_eventId"),
        Index(value = ["taskId", "taskRunId", "sequence", "eventId"], name = "index_agent_run_event_taskId_taskRunId_sequence_eventId"),
        Index(value = ["taskId", "type", "sequence", "eventId"], name = "index_agent_run_event_taskId_type_sequence_eventId"),
        Index(value = ["taskId", "timestampMs", "sequence", "eventId"], name = "index_agent_run_event_taskId_timestampMs_sequence_eventId"),
    ],
)
data class AgentRunEventEntity(
    /** Stable key; also the LazyColumn key. */
    @PrimaryKey val eventId: String,
    val runId: String,
    val sequence: Long,
    val timestampMs: Long,
    val parentId: String? = null,
    /** Stable logical action owner shared by request/start/output/completion phases. */
    @ColumnInfo(defaultValue = "NULL") val actionId: String? = null,
    /** UnifiedTraceCategory name. */
    val category: String,
    val type: String,
    val title: String,
    val status: String,
    val durationMs: Long? = null,
    /** Stable machine code, translated by the UI; never a raw provider error. */
    val errorCode: String? = null,
    @ColumnInfo(name = "inputPreview") val inputPreview: String = "",
    @ColumnInfo(name = "outputPreview") val outputPreview: String = "",
    /** Workspace blob id holding the full output, when it exceeded the preview cap. */
    val blobRef: String? = null,
    val taskId: String? = null,
    val taskRunId: String? = null,
)

/** Projection progress is in the read-model database and can always be discarded/rebuilt. */
@Entity(tableName = "agent_run_projection_cursor")
data class AgentRunProjectionCursorEntity(
    @PrimaryKey val taskId: String,
    val lastSequence: Long,
    val lastEventId: String,
    val updatedAtMs: Long,
)

/** Stable keyset position exposed by the derived run read model. */
data class AgentRunPageCursor(val sequence: Long, val eventId: String)

@Dao
interface AgentRunDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRun(run: AgentRunEntity)

    /** Updates a run in place so its CASCADE-owned event rows remain intact. */
    @Update
    suspend fun updateRun(run: AgentRunEntity): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEvents(events: List<AgentRunEventEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEvent(event: AgentRunEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProjectionCursor(cursor: AgentRunProjectionCursorEntity)

    @Query("SELECT * FROM agent_run_projection_cursor WHERE taskId=:taskId LIMIT 1")
    suspend fun projectionCursor(taskId: String): AgentRunProjectionCursorEntity?

    @Query("SELECT * FROM agent_run WHERE id=:id LIMIT 1")
    suspend fun runById(id: String): AgentRunEntity?

    @Query("SELECT * FROM agent_run_event WHERE eventId=:eventId LIMIT 1")
    suspend fun eventById(eventId: String): AgentRunEventEntity?

    @Query("DELETE FROM agent_run WHERE canonicalTaskId=:taskId")
    suspend fun deleteCanonicalTaskRuns(taskId: String)

    @Query("DELETE FROM agent_run_projection_cursor WHERE taskId=:taskId")
    suspend fun deleteProjectionCursor(taskId: String)

    @Query("SELECT * FROM agent_run_event WHERE taskId=:taskId AND (sequence>:afterSequence OR (sequence=:afterSequence AND eventId>:afterEventId)) ORDER BY sequence,eventId LIMIT :limit")
    fun pageEventsByTask(taskId: String, afterSequence: Long, afterEventId: String, limit: Int): List<AgentRunEventEntity>

    @Query("SELECT * FROM agent_run_event WHERE taskId=:taskId AND taskRunId=:taskRunId AND (sequence>:afterSequence OR (sequence=:afterSequence AND eventId>:afterEventId)) ORDER BY sequence,eventId LIMIT :limit")
    fun pageEventsByTaskRun(taskId: String, taskRunId: String, afterSequence: Long, afterEventId: String, limit: Int): List<AgentRunEventEntity>

    @Query("SELECT * FROM agent_run_event WHERE taskId=:taskId AND type=:eventType AND (sequence>:afterSequence OR (sequence=:afterSequence AND eventId>:afterEventId)) ORDER BY sequence,eventId LIMIT :limit")
    fun pageEventsByType(taskId: String, eventType: String, afterSequence: Long, afterEventId: String, limit: Int): List<AgentRunEventEntity>

    @Query("SELECT * FROM agent_run_event WHERE taskId=:taskId AND timestampMs>=:fromInclusive AND timestampMs<:toExclusive AND (sequence>:afterSequence OR (sequence=:afterSequence AND eventId>:afterEventId)) ORDER BY sequence,eventId LIMIT :limit")
    fun pageEventsByTime(taskId: String, fromInclusive: Long, toExclusive: Long, afterSequence: Long, afterEventId: String, limit: Int): List<AgentRunEventEntity>

    @Transaction
    suspend fun applyCanonicalProjection(
        run: AgentRunEntity,
        event: AgentRunEventEntity,
        cursor: AgentRunProjectionCursorEntity,
    ): Boolean {
        val currentCursor = projectionCursor(cursor.taskId)
        // A cursor is only a progress hint, not proof that this event exists in
        // the derived store.  A crash/rebuild or an older buggy projection may
        // leave a missing row behind a newer cursor; deduplicate by eventId and
        // repair that hole instead of silently dropping the canonical event.
        if (eventById(event.eventId) != null) return false
        val existingRun = runById(run.id)
        val existingTerminal = existingRun?.status in setOf("COMPLETED", "FAILED", "CANCELLED")
        val nextSequence = maxOf(currentCursor?.lastSequence ?: 0L, event.sequence)
        val nextEventId = if (event.sequence >= (currentCursor?.lastSequence ?: 0L)) {
            event.eventId
        } else {
            currentCursor?.lastEventId ?: event.eventId
        }
        val mergedRun = if (existingRun == null) run else existingRun.copy(
            title = existingRun.title.ifBlank { run.title },
            status = when {
                existingTerminal -> existingRun.status
                run.status == "RECORDED" -> existingRun.status
                else -> run.status
            },
            startedAtMs = minOf(existingRun.startedAtMs, run.startedAtMs),
            endedAtMs = if (existingTerminal) existingRun.endedAtMs else run.endedAtMs ?: existingRun.endedAtMs,
            executionId = existingRun.executionId.ifBlank { run.executionId },
            sessionId = existingRun.sessionId.ifBlank { run.sessionId },
            messageId = existingRun.messageId ?: run.messageId,
            canonicalTaskId = run.canonicalTaskId,
            taskRunId = run.taskRunId,
            lastCanonicalSequence = maxOf(existingRun.lastCanonicalSequence, nextSequence),
        )
        if (existingRun == null) {
            upsertRun(mergedRun)
        } else {
            check(updateRun(mergedRun) == 1) { "Canonical projection run disappeared during update" }
        }
        val inserted = insertEvent(event)
        if (inserted == -1L) {
            val already = eventById(event.eventId)
            check(already == event) { "Canonical projection eventId conflict" }
        }
        upsertProjectionCursor(cursor.copy(lastSequence = nextSequence, lastEventId = nextEventId))
        return true
    }

    @Transaction
    suspend fun clearCanonicalProjection(taskId: String) {
        deleteCanonicalTaskRuns(taskId)
        deleteProjectionCursor(taskId)
    }

    @Transaction
    suspend fun replaceRun(run: AgentRunEntity, events: List<AgentRunEventEntity>) {
        deleteEvents(run.id)
        upsertRun(run)
        upsertEvents(events)
    }

    @Query("DELETE FROM agent_run_event WHERE runId = :runId")
    suspend fun deleteEvents(runId: String)

    @Query("SELECT * FROM agent_run ORDER BY (status = 'RUNNING') DESC, startedAtMs DESC")
    fun observeRuns(): Flow<List<AgentRunEntity>>

    /** Searches headers and indexed event metadata without materialising every event row. */
    @Query("""
        SELECT DISTINCT r.* FROM agent_run AS r
        LEFT JOIN agent_run_event AS e ON e.runId = r.id
        WHERE r.id LIKE '%' || :query || '%'
           OR r.title LIKE '%' || :query || '%'
           OR r.request LIKE '%' || :query || '%'
           OR r.answer LIKE '%' || :query || '%'
           OR r.executionId LIKE '%' || :query || '%'
           OR r.sessionId LIKE '%' || :query || '%'
           OR r.canonicalTaskId LIKE '%' || :query || '%'
           OR r.taskRunId LIKE '%' || :query || '%'
           OR e.eventId LIKE '%' || :query || '%'
           OR e.taskId LIKE '%' || :query || '%'
           OR e.taskRunId LIKE '%' || :query || '%'
           OR e.type LIKE '%' || :query || '%'
           OR e.title LIKE '%' || :query || '%'
           OR e.inputPreview LIKE '%' || :query || '%'
           OR e.outputPreview LIKE '%' || :query || '%'
           OR e.errorCode LIKE '%' || :query || '%'
           OR e.actionId LIKE '%' || :query || '%'
           OR e.parentId LIKE '%' || :query || '%'
        ORDER BY (r.status = 'RUNNING') DESC, r.startedAtMs DESC
        LIMIT 200
    """)
    suspend fun searchRuns(query: String): List<AgentRunEntity>

    @Query("SELECT * FROM agent_run WHERE id = :id")
    fun observeRun(id: String): Flow<AgentRunEntity?>

    @Query("SELECT * FROM agent_run_event WHERE runId = :runId ORDER BY sequence ASC")
    fun observeEvents(runId: String): Flow<List<AgentRunEventEntity>>

    /** Keyset-equivalent Room paging source; only the visible window is read by Compose. */
    @Query("SELECT * FROM agent_run_event WHERE runId = :runId ORDER BY sequence ASC, eventId ASC")
    fun pageEvents(runId: String): PagingSource<Int, AgentRunEventEntity>

    @Query("DELETE FROM agent_run WHERE id = :id")
    suspend fun deleteRun(id: String)

    @Query("DELETE FROM agent_run_projection_cursor")
    suspend fun clearAllProjectionCursors()

    @Transaction
    suspend fun clearAll() {
        clearRuns()
        clearAllProjectionCursors()
    }

    @Query("DELETE FROM agent_run")
    suspend fun clearRuns()

    /** Keeps the [keep] newest runs; events go with their run (foreign key cascade). */
    @Query("DELETE FROM agent_run WHERE id NOT IN (SELECT id FROM agent_run ORDER BY startedAtMs DESC LIMIT :keep)")
    suspend fun pruneTo(keep: Int)
}

@Database(
    entities = [AgentRunEntity::class, AgentRunEventEntity::class, AgentRunProjectionCursorEntity::class],
    version = AgentRunDatabase.VERSION,
    // Standalone database: its schema is not part of AiriDatabase migrations.
    exportSchema = false,
)
abstract class AgentRunDatabase : RoomDatabase() {
    abstract fun runDao(): AgentRunDao

    companion object {
        const val VERSION = 4

        /** 1 → 2: full request and answer text. Additive, so existing history is kept. */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_run ADD COLUMN request TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE agent_run ADD COLUMN answer TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_run_event ADD COLUMN actionId TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE agent_run ADD COLUMN canonicalTaskId TEXT")
                db.execSQL("ALTER TABLE agent_run ADD COLUMN taskRunId TEXT")
                db.execSQL("ALTER TABLE agent_run ADD COLUMN lastCanonicalSequence INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE agent_run_event ADD COLUMN taskId TEXT")
                db.execSQL("ALTER TABLE agent_run_event ADD COLUMN taskRunId TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_run_canonicalTaskId ON agent_run(canonicalTaskId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_run_event_taskId_sequence_eventId ON agent_run_event(taskId, sequence, eventId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_run_event_taskId_taskRunId_sequence_eventId ON agent_run_event(taskId, taskRunId, sequence, eventId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_run_event_taskId_type_sequence_eventId ON agent_run_event(taskId, type, sequence, eventId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_agent_run_event_taskId_timestampMs_sequence_eventId ON agent_run_event(taskId, timestampMs, sequence, eventId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS agent_run_projection_cursor (taskId TEXT NOT NULL PRIMARY KEY, lastSequence INTEGER NOT NULL, lastEventId TEXT NOT NULL, updatedAtMs INTEGER NOT NULL)")
            }
        }
    }
}
