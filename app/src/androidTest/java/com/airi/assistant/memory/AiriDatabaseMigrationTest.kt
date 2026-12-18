package com.airi.assistant.memory

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.airi.assistant.memory.entity.ChatMessage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiriDatabaseMigrationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private var database: AiriDatabase? = null

    @Before
    fun setUp() {
        context.deleteDatabase(DATABASE_NAME)
    }

    @After
    fun tearDown() {
        database?.close()
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun migratesVersionOneDataToCurrentSchemaWithoutLossOrIndexDrift() = runBlocking {
        createVersionOneDatabase()

        database = Room.databaseBuilder(context, AiriDatabase::class.java, DATABASE_NAME)
            .addMigrations(*AiriDatabase.migrations())
            .allowMainThreadQueries()
            .build()

        database!!.openHelper.writableDatabase

        val migrated = database!!.memoryDao().getSessionMessages("default")
        assertEquals(1, migrated.size)
        assertEquals("A preserved message", migrated.single().content)
        assertEquals("default", migrated.single().sessionId)
        assertEquals(0, migrated.single().feedback)
        assertNull(migrated.single().attachmentJson)
        assertNull(migrated.single().partsJson)

        val defaultSession = database!!.sessionDao().getSession("default")
        assertNotNull(defaultSession)
        assertEquals("Previous Chat", defaultSession!!.title)
        assertEquals("DEFAULT", defaultSession.titleSource)
        assertEquals(false, defaultSession.isPinned)

        val tables = database!!.openHelper.writableDatabase.query(
            "SELECT name FROM sqlite_master WHERE type = 'table'"
        ).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
        assertTrue("message_embedding" in tables)
        assertTrue("audit_log" in tables)
        assertTrue("workspace_artifact" in tables)
        assertTrue("memory_sync_mutations" in tables)
        assertTrue("durable_tasks" in tables)
        assertTrue("durable_task_runs" in tables)
        assertTrue("durable_task_steps" in tables)
        assertTrue("durable_external_operations" in tables)
        assertTrue("durable_task_events" in tables)
        assertTrue("durable_task_outbox" in tables)
        assertTrue("durable_task_imports" in tables)
        assertTrue("durable_task_leases" in tables)
        // v25→v26 adds the unique durable outbox workKey used by WorkManager
        // dispatch. The migrated database must reach the current production
        // contract, not stop at the previous schema version.
        assertEquals(26, database!!.openHelper.writableDatabase.version)
        val messageColumns = database!!.openHelper.writableDatabase.query(
            "PRAGMA table_info('episodic_memory')"
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) } }
        assertTrue("partsJson" in messageColumns)
        val durableTaskColumns = database!!.openHelper.writableDatabase.query(
            "PRAGMA table_info('durable_tasks')"
        ).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
        }
        assertTrue("stateVersion" in durableTaskColumns)
        val eventColumns = database!!.openHelper.writableDatabase.query(
            "PRAGMA table_info('durable_task_events')"
        ).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
        }
        assertTrue("source" in eventColumns)
        assertTrue("idempotencyKey" in eventColumns)
        assertTrue(setOf(
            "eventType", "schemaVersion", "occurredAt", "recordedAt", "taskRunId",
            "parentId", "actionId", "payloadRef", "payloadPreview", "durability",
            "executionId", "traceId", "messageId", "causationId", "sourceSequence"
        ).all { it in eventColumns })
        val eventIndices = database!!.openHelper.writableDatabase.query(
            "PRAGMA index_list('durable_task_events')"
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) } }
        assertTrue("index_durable_task_events_taskId_idempotencyKey" in eventIndices)
        assertTrue("index_durable_task_events_eventId" in eventIndices)
        assertTrue("index_durable_task_events_taskId_taskRunId_sequence" in eventIndices)
        assertTrue("index_durable_task_events_taskId_eventType_recordedAtMs" in eventIndices)
        val taskIndices = database!!.openHelper.writableDatabase.query(
            "PRAGMA index_list('durable_tasks')"
        ).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
        }
        assertTrue("index_durable_tasks_status_updatedAtMs" in taskIndices)
        assertTrue("index_durable_tasks_projectId_updatedAtMs" in taskIndices)
        assertTrue("index_durable_tasks_ownerId_updatedAtMs" in taskIndices)
        val outboxIndices = database!!.openHelper.writableDatabase.query(
            "PRAGMA index_list('durable_task_outbox')"
        ).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
        }
        assertTrue("index_durable_task_outbox_state_createdAtMs" in outboxIndices)
        assertTrue("index_durable_task_outbox_taskId_command" in outboxIndices)
        val runIndices = database!!.openHelper.writableDatabase.query(
            "PRAGMA index_list('durable_task_runs')"
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) } }
        assertTrue("index_durable_task_runs_taskId_startedAtMs" in runIndices)
        val stepIndices = database!!.openHelper.writableDatabase.query(
            "PRAGMA index_list('durable_task_steps')"
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) } }
        assertTrue("index_durable_task_steps_taskId_runId" in stepIndices)
        assertTrue("index_durable_task_steps_taskId_status" in stepIndices)
        val outboxColumns = database!!.openHelper.writableDatabase.query(
            "PRAGMA table_info('durable_task_outbox')"
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) } }
        assertTrue(setOf("nextAttemptAtMs", "lastErrorCode", "taskRunId", "stepId", "operationType", "workKey").all { it in outboxColumns })
        val leaseColumns = database!!.openHelper.writableDatabase.query(
            "PRAGMA table_info('durable_task_leases')"
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) } }
        assertTrue(setOf("taskId", "taskRunId", "stepId", "leaseId", "leaseEpoch", "expiresAt", "stateVersion").all { it in leaseColumns })
        val leaseIndices = database!!.openHelper.writableDatabase.query(
            "PRAGMA index_list('durable_task_leases')"
        ).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) } }
        assertTrue("index_durable_task_leases_expiresAt" in leaseIndices)
        assertTrue("index_durable_task_leases_leaseId" in leaseIndices)
        val artifactColumns = database!!.openHelper.writableDatabase.query(
            "PRAGMA table_info('workspace_artifact')"
        ).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
        }
        assertTrue(setOf(
            "projectId", "taskId", "runId", "stepId", "toolId", "modelId",
            "provenanceSummary", "contentHash", "ownerUserId", "taskRunId",
            "sourceExecutionId", "retentionPolicy", "redactionStatus", "storageLocation"
        ).all { it in artifactColumns })
        val artifactIndices = database!!.openHelper.writableDatabase.query(
            "PRAGMA index_list('workspace_artifact')"
        ).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(1))
            }
        }
        assertTrue("index_workspace_artifact_projectId" in artifactIndices)
        assertTrue("index_workspace_artifact_projectId_taskId_runId_stepId" in artifactIndices)
        assertTrue("index_workspace_artifact_ownerUserId" in artifactIndices)
        assertTrue("index_workspace_artifact_sourceExecutionId" in artifactIndices)

        val memoryIndices = database!!.openHelper.writableDatabase.query(
            "PRAGMA index_list('episodic_memory')"
        ).use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(1))
            }
        }
        assertTrue("index_episodic_memory_project_scope" in memoryIndices)
        assertTrue("index_episodic_memory_expiry" in memoryIndices)
        assertFalse("index_episodic_memory_projectId_memoryScope" in memoryIndices)
        assertFalse("index_episodic_memory_expiresAtMs" in memoryIndices)
    }

    @Test
    fun pruneContractReturnsOldManifestRowsAndFindsSurvivingFileReferences() = runBlocking {
        database = Room.inMemoryDatabaseBuilder(context, AiriDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dao = database!!.memoryDao()
        val sharedManifest = """[{"file_name":"shared.png"}]"""
        dao.insertMessage(ChatMessage(sessionId = "prune", role = "user", content = "old", timestamp = 1, attachmentJson = sharedManifest))
        dao.insertMessage(ChatMessage(sessionId = "prune", role = "user", content = "new", timestamp = 2, attachmentJson = sharedManifest))

        val candidates = dao.getOldSessionMessagesToPrune("prune", keepRecent = 1)
        assertEquals(1, candidates.size)
        assertEquals(sharedManifest, candidates.single().attachmentJson)
        dao.pruneOldSessionMessages("prune", keepRecent = 1)

        assertEquals(1, dao.countSessionMessages("prune"))
        assertEquals(listOf(sharedManifest), dao.getAttachmentMetadataCandidates("shared.png"))
    }

    private fun createVersionOneDatabase() {
        context.openOrCreateDatabase(DATABASE_NAME, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL(
                "CREATE TABLE episodic_memory (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "role TEXT NOT NULL, " +
                    "content TEXT NOT NULL, " +
                    "timestamp INTEGER NOT NULL, " +
                    "emotionState TEXT)"
            )
            db.execSQL(
                "CREATE TABLE semantic_memory (" +
                    "key TEXT NOT NULL PRIMARY KEY, " +
                    "value TEXT NOT NULL, " +
                    "category TEXT NOT NULL, " +
                    "lastUpdated INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE behavior_stats (" +
                    "key TEXT NOT NULL PRIMARY KEY, " +
                    "shownCount INTEGER NOT NULL, " +
                    "acceptedCount INTEGER NOT NULL, " +
                    "dismissedCount INTEGER NOT NULL, " +
                    "lastUpdated INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE context_cache (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "screenText TEXT NOT NULL, " +
                    "sourceApp TEXT NOT NULL, " +
                    "detectedIntent TEXT NOT NULL, " +
                    "timestamp INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE usage_stats (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "featureName TEXT NOT NULL, " +
                    "usageCount INTEGER NOT NULL, " +
                    "lastUsedTimestamp INTEGER NOT NULL)"
            )
            db.execSQL(
                "INSERT INTO episodic_memory(role, content, timestamp, emotionState) " +
                    "VALUES ('user', 'A preserved message', 1000, NULL)"
            )
            db.version = 1
        }
    }

    private companion object {
        const val DATABASE_NAME = "airi_migration_test"
    }
}
