package com.airi.desktop

import com.airi.core.tasks.TaskCheckpoint
import com.airi.core.tasks.TaskEvent
import com.airi.core.tasks.TaskEventAppendResult
import com.airi.core.tasks.TaskEventType
import com.airi.core.tasks.TaskSnapshot
import com.airi.core.tasks.TaskStatus
import com.airi.core.tasks.TaskStore
import com.airi.core.tasks.TASK_SCHEMA_VERSION
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.sql.SQLException

/** SQLite/JDBC desktop adapter for the platform-neutral core-domain v1 task schema. */
class SQLiteDesktopTaskStore(databaseFile: Path) : TaskStore {
    private val connection: Connection
    private var closed = false

    init {
        databaseFile.toAbsolutePath().parent?.let(Files::createDirectories)
        connection = DriverManager.getConnection("jdbc:sqlite:${databaseFile.toAbsolutePath()}")
        connection.createStatement().use { statement ->
            statement.execute("PRAGMA foreign_keys = ON")
            statement.execute("PRAGMA busy_timeout = 5000")
        }
        initializeSchema()
    }

    @Synchronized
    override fun create(snapshot: TaskSnapshot, initialEvent: TaskEvent): Boolean {
        require(snapshot.revision == 0L) { "New tasks must start at revision 0" }
        require(snapshot.status == TaskStatus.QUEUED) { "New tasks must start queued" }
        require(initialEvent.taskId == snapshot.taskId && initialEvent.sequence == 1L)
        require(initialEvent.type == TaskEventType.CREATED)
        return try {
            transaction {
                connection.prepareStatement(
                    """INSERT INTO desktop_tasks
                       (task_id, kind, status, revision, schema_version, summary, created_at, updated_at)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent()
                ).use { statement ->
                    bindSnapshot(statement, snapshot)
                    statement.executeUpdate()
                }
                writeCheckpoint(snapshot.taskId, snapshot.checkpoint)
                if (appendEventInTransaction(initialEvent) != TaskEventAppendResult.APPENDED) {
                    throw AbortMutation()
                }
                true
            }
        } catch (_: AbortMutation) {
            false
        } catch (error: SQLException) {
            if (error.message?.contains("UNIQUE", ignoreCase = true) == true) false else throw error
        }
    }

    @Synchronized
    override fun get(taskId: String): TaskSnapshot? {
        ensureOpen()
        connection.prepareStatement(
            """SELECT task_id, kind, status, revision, schema_version, summary, created_at, updated_at
               FROM desktop_tasks WHERE task_id = ?""".trimIndent()
        ).use { statement ->
            statement.setString(1, taskId)
            statement.executeQuery().use { rows -> return if (rows.next()) readSnapshot(rows) else null }
        }
    }

    @Synchronized
    override fun list(status: TaskStatus?): List<TaskSnapshot> {
        ensureOpen()
        val sql = if (status == null) {
            "SELECT task_id, kind, status, revision, schema_version, summary, created_at, updated_at FROM desktop_tasks ORDER BY created_at, task_id"
        } else {
            "SELECT task_id, kind, status, revision, schema_version, summary, created_at, updated_at FROM desktop_tasks WHERE status = ? ORDER BY created_at, task_id"
        }
        connection.prepareStatement(sql).use { statement ->
            if (status != null) statement.setString(1, status.name)
            statement.executeQuery().use { rows ->
                val snapshots = mutableListOf<TaskSnapshot>()
                while (rows.next()) snapshots += readSnapshot(rows)
                return snapshots
            }
        }
    }

    @Synchronized
    override fun events(taskId: String): List<TaskEvent> {
        ensureOpen()
        connection.prepareStatement(
            """SELECT event_id, task_id, sequence, event_type, occurred_at
               FROM desktop_task_events WHERE task_id = ? ORDER BY sequence""".trimIndent()
        ).use { statement ->
            statement.setString(1, taskId)
            statement.executeQuery().use { rows ->
                val result = mutableListOf<TaskEvent>()
                while (rows.next()) result += readEvent(rows)
                return result
            }
        }
    }

    @Synchronized
    override fun appendEvent(event: TaskEvent): TaskEventAppendResult {
        ensureOpen()
        return transaction { appendEventInTransaction(event) }
    }

    @Synchronized
    override fun compareAndSet(snapshot: TaskSnapshot, expectedRevision: Long, event: TaskEvent?): Boolean {
        require(snapshot.revision == expectedRevision + 1) { "A mutation must increment revision exactly once" }
        require(event == null || event.taskId == snapshot.taskId)
        return try {
            transaction {
                connection.prepareStatement(
                    """UPDATE desktop_tasks SET kind = ?, status = ?, revision = ?, schema_version = ?,
                       summary = ?, created_at = ?, updated_at = ? WHERE task_id = ? AND revision = ?""".trimIndent()
                ).use { statement ->
                    statement.setString(1, snapshot.kind)
                    statement.setString(2, snapshot.status.name)
                    statement.setLong(3, snapshot.revision)
                    statement.setInt(4, snapshot.schemaVersion)
                    statement.setString(5, snapshot.summary)
                    statement.setLong(6, snapshot.createdAtMillis)
                    statement.setLong(7, snapshot.updatedAtMillis)
                    statement.setString(8, snapshot.taskId)
                    statement.setLong(9, expectedRevision)
                    if (statement.executeUpdate() != 1) throw AbortMutation()
                }
                writeCheckpoint(snapshot.taskId, snapshot.checkpoint)
                if (event != null && appendEventInTransaction(event) != TaskEventAppendResult.APPENDED) {
                    throw AbortMutation()
                }
                true
            }
        } catch (_: AbortMutation) {
            false
        }
    }

    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            connection.close()
        }
    }

    private fun initializeSchema() {
        val currentVersion = connection.createStatement().use { statement ->
            statement.executeQuery("PRAGMA user_version").use { rows -> rows.next(); rows.getInt(1) }
        }
        require(currentVersion <= SCHEMA_VERSION) {
            "Database schema $currentVersion is newer than supported schema $SCHEMA_VERSION"
        }
        if (currentVersion == SCHEMA_VERSION) return

        transaction {
            connection.createStatement().use { statement ->
                statement.execute(
                    """CREATE TABLE IF NOT EXISTS desktop_tasks (
                       task_id TEXT PRIMARY KEY NOT NULL,
                       kind TEXT NOT NULL,
                       status TEXT NOT NULL CHECK (status IN ('QUEUED','RUNNING','PAUSED','SUCCEEDED','FAILED','CANCELLED')),
                       revision INTEGER NOT NULL CHECK (revision >= 0),
                       schema_version INTEGER NOT NULL,
                       summary TEXT NOT NULL,
                       created_at INTEGER NOT NULL,
                       updated_at INTEGER NOT NULL CHECK (updated_at >= created_at)
                       )""".trimIndent()
                )
                statement.execute(
                    """CREATE TABLE IF NOT EXISTS desktop_task_checkpoints (
                       task_id TEXT PRIMARY KEY NOT NULL REFERENCES desktop_tasks(task_id) ON DELETE CASCADE,
                       format_version INTEGER NOT NULL,
                       updated_at INTEGER NOT NULL,
                       content TEXT NOT NULL
                       )""".trimIndent()
                )
                statement.execute(
                    """CREATE TABLE IF NOT EXISTS desktop_task_events (
                       event_id TEXT PRIMARY KEY NOT NULL,
                       task_id TEXT NOT NULL REFERENCES desktop_tasks(task_id) ON DELETE CASCADE,
                       sequence INTEGER NOT NULL CHECK (sequence > 0),
                       event_type TEXT NOT NULL CHECK (event_type IN
                         ('CREATED','STARTED','CHECKPOINT_SAVED','PAUSED','SUCCEEDED','FAILED','CANCEL_REQUESTED','RECOVERED_PAUSED')),
                       occurred_at INTEGER NOT NULL,
                       UNIQUE(task_id, sequence)
                       )""".trimIndent()
                )
                statement.execute("CREATE INDEX IF NOT EXISTS index_desktop_tasks_status_created ON desktop_tasks(status, created_at)")
                statement.execute("CREATE INDEX IF NOT EXISTS index_desktop_task_events_task_sequence ON desktop_task_events(task_id, sequence)")
                statement.execute("PRAGMA user_version = $SCHEMA_VERSION")
            }
        }
    }

    private fun readSnapshot(row: ResultSet): TaskSnapshot {
        val taskId = row.getString("task_id")
        val checkpoint = connection.prepareStatement(
            "SELECT format_version, updated_at, content FROM desktop_task_checkpoints WHERE task_id = ?"
        ).use { statement ->
            statement.setString(1, taskId)
            statement.executeQuery().use { rows ->
                if (rows.next()) TaskCheckpoint(
                    formatVersion = rows.getInt("format_version"),
                    updatedAtMillis = rows.getLong("updated_at"),
                    content = rows.getString("content")
                ) else null
            }
        }
        return TaskSnapshot(
            taskId = taskId,
            kind = row.getString("kind"),
            status = TaskStatus.valueOf(row.getString("status")),
            revision = row.getLong("revision"),
            schemaVersion = row.getInt("schema_version"),
            summary = row.getString("summary"),
            createdAtMillis = row.getLong("created_at"),
            updatedAtMillis = row.getLong("updated_at"),
            checkpoint = checkpoint
        )
    }

    private fun readEvent(row: ResultSet): TaskEvent = TaskEvent(
        eventId = row.getString("event_id"),
        taskId = row.getString("task_id"),
        sequence = row.getLong("sequence"),
        type = TaskEventType.valueOf(row.getString("event_type")),
        occurredAtMillis = row.getLong("occurred_at")
    )

    private fun bindSnapshot(statement: java.sql.PreparedStatement, snapshot: TaskSnapshot) {
        statement.setString(1, snapshot.taskId)
        statement.setString(2, snapshot.kind)
        statement.setString(3, snapshot.status.name)
        statement.setLong(4, snapshot.revision)
        statement.setInt(5, snapshot.schemaVersion)
        statement.setString(6, snapshot.summary)
        statement.setLong(7, snapshot.createdAtMillis)
        statement.setLong(8, snapshot.updatedAtMillis)
    }

    private fun writeCheckpoint(taskId: String, checkpoint: TaskCheckpoint?) {
        if (checkpoint == null) {
            connection.prepareStatement("DELETE FROM desktop_task_checkpoints WHERE task_id = ?").use { statement ->
                statement.setString(1, taskId)
                statement.executeUpdate()
            }
        } else {
            connection.prepareStatement(
                """INSERT INTO desktop_task_checkpoints(task_id, format_version, updated_at, content)
                   VALUES (?, ?, ?, ?) ON CONFLICT(task_id) DO UPDATE SET
                   format_version = excluded.format_version, updated_at = excluded.updated_at, content = excluded.content""".trimIndent()
            ).use { statement ->
                statement.setString(1, taskId)
                statement.setInt(2, checkpoint.formatVersion)
                statement.setLong(3, checkpoint.updatedAtMillis)
                statement.setString(4, checkpoint.content)
                statement.executeUpdate()
            }
        }
    }

    private fun appendEventInTransaction(event: TaskEvent): TaskEventAppendResult {
        val existing = connection.prepareStatement(
            "SELECT task_id, sequence, event_type, occurred_at FROM desktop_task_events WHERE event_id = ?"
        ).use { statement ->
            statement.setString(1, event.eventId)
            statement.executeQuery().use { rows ->
                if (!rows.next()) null else TaskEvent(
                    eventId = event.eventId,
                    taskId = rows.getString("task_id"),
                    sequence = rows.getLong("sequence"),
                    type = TaskEventType.valueOf(rows.getString("event_type")),
                    occurredAtMillis = rows.getLong("occurred_at")
                )
            }
        }
        if (existing != null) return if (existing == event) TaskEventAppendResult.DUPLICATE else TaskEventAppendResult.CONFLICT

        val taskExists = connection.prepareStatement("SELECT 1 FROM desktop_tasks WHERE task_id = ?").use { statement ->
            statement.setString(1, event.taskId)
            statement.executeQuery().use { it.next() }
        }
        if (!taskExists) return TaskEventAppendResult.CONFLICT

        val lastSequence = connection.prepareStatement("SELECT COALESCE(MAX(sequence), 0) FROM desktop_task_events WHERE task_id = ?").use { statement ->
            statement.setString(1, event.taskId)
            statement.executeQuery().use { rows -> rows.next(); rows.getLong(1) }
        }
        if (event.sequence != lastSequence + 1) return TaskEventAppendResult.OUT_OF_ORDER

        connection.prepareStatement(
            "INSERT INTO desktop_task_events(event_id, task_id, sequence, event_type, occurred_at) VALUES (?, ?, ?, ?, ?)"
        ).use { statement ->
            statement.setString(1, event.eventId)
            statement.setString(2, event.taskId)
            statement.setLong(3, event.sequence)
            statement.setString(4, event.type.name)
            statement.setLong(5, event.occurredAtMillis)
            statement.executeUpdate()
        }
        return TaskEventAppendResult.APPENDED
    }

    private inline fun <T> transaction(block: () -> T): T {
        ensureOpen()
        connection.autoCommit = false
        try {
            val result = block()
            connection.commit()
            return result
        } catch (error: Throwable) {
            runCatching { connection.rollback() }
            throw error
        } finally {
            runCatching { connection.autoCommit = true }
        }
    }

    private fun ensureOpen() {
        check(!closed) { "Task store is closed" }
    }

    private class AbortMutation : RuntimeException()

    companion object {
        const val SCHEMA_VERSION: Int = TASK_SCHEMA_VERSION
    }
}
