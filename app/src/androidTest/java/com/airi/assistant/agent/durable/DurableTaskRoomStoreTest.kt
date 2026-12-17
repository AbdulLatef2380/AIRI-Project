package com.airi.assistant.agent.durable

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.airi.assistant.memory.AiriDatabase
import com.airi.assistant.core.CanonicalTaskEvent
import com.airi.assistant.data.run.AgentRunDatabase
import com.airi.assistant.data.run.AgentRunStore
import java.io.File
import java.nio.charset.StandardCharsets
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DurableTaskRoomStoreTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, AiriDatabase::class.java)
        .allowMainThreadQueries()
        .addMigrations(*AiriDatabase.migrations())
        .build()
    private val directory = File(context.cacheDir, "durable-task-room-store-test").apply { mkdirs() }
    private var runDatabase: AgentRunDatabase? = null

    @After
    fun close() {
        database.close()
        runDatabase?.close()
        runDatabase = null
        AgentRunStore.attachDatabaseForTests(null)
        directory.deleteRecursively()
    }

    @Test
    fun importCommitsVerifiedRowsAndLeavesOriginalJsonByteForByteUntouched() {
        val source = File(directory, "durable_tasks.json")
        val original = DurableTaskJsonCodec().encode(listOf(task("imported-task")))
            .toByteArray(StandardCharsets.UTF_8)
        source.writeBytes(original)

        val result = DurableTaskRoomStore(database).importLegacyJsonAndLoad(source)

        assertEquals(1, result.importedCount)
        assertTrue(result.importedNow)
        assertTrue(result.sourceJsonRetained)
        assertEquals(original.toList(), source.readBytes().toList())
        assertEquals("imported-task", result.tasks.single().id)
        assertEquals(1, database.durableTaskDao().taskCount())
        assertNotNull(database.durableTaskDao().importRecord(DurableTaskRoomStore.LEGACY_IMPORT_ID))

        val reopened = DurableTaskRoomStore(database).importLegacyJsonAndLoad(source)
        assertFalse(reopened.importedNow)
        assertEquals(result.tasks, reopened.tasks)
        assertEquals(original.toList(), source.readBytes().toList())
    }

    @Test
    fun injectedImportFailureRollsBackEveryRowAndPreservesOriginalSource() {
        val source = File(directory, "durable_tasks.json")
        val original = DurableTaskJsonCodec().encode(listOf(task("must-rollback")))
            .toByteArray(StandardCharsets.UTF_8)
        source.writeBytes(original)
        val store = DurableTaskRoomStore(database, beforeImportMarker = {
            throw IllegalStateException("simulated process failure before import marker")
        })

        assertTrue(runCatching { store.importLegacyJsonAndLoad(source) }.isFailure)
        assertEquals(0, database.durableTaskDao().taskCount())
        assertEquals(null, database.durableTaskDao().importRecord(DurableTaskRoomStore.LEGACY_IMPORT_ID))
        assertTrue(source.exists())
        assertEquals(original.toList(), source.readBytes().toList())
    }

    @Test
    fun taskAndScheduleIntentRollbackTogetherWhenCommitFails() {
        val store = DurableTaskRoomStore(database, beforeOutboxCommit = {
            throw IllegalStateException("simulated failure after outbox insert")
        })

        assertTrue(runCatching { store.persist(task("atomic-task"), scheduleOutbox = true) }.isFailure)
        assertEquals(0, database.durableTaskDao().taskCount())
        assertTrue(database.durableTaskDao().pendingOutbox(System.currentTimeMillis()).isEmpty())
    }

    @Test
    fun taskRunStepExternalOperationAndTimelineProjectionShareTaskTransaction() {
        val source = File(directory, "durable_tasks.json")
        source.writeText(DurableTaskJsonCodec().encode(listOf(richTask("rich-task"))))

        val imported = DurableTaskRoomStore(database).importLegacyJsonAndLoad(source).tasks.single()

        assertEquals(1, database.durableTaskDao().runCount(imported.id))
        assertEquals(1, database.durableTaskDao().stepCount(imported.id))
        assertEquals(1, database.durableTaskDao().externalOperationCount(imported.id))
        assertEquals(1, database.durableTaskDao().operationCount(imported.id))
        val journal = database.durableTaskDao().events(imported.id)
        assertEquals(1, journal.size)
        assertEquals(DurableTaskEventEntity.SOURCE_TASK_TIMELINE, journal.single().source)
        assertEquals("${imported.id}:0", journal.single().idempotencyKey)
    }

    @Test
    fun taskAndScheduleIntentCommitAtomicallyAndDispatchCanBeRetriedIdempotently() {
        val store = DurableTaskRoomStore(database)
        store.persist(task("atomic-success"), scheduleOutbox = true)
        store.persist(task("atomic-success"), scheduleOutbox = true)

        val first = store.pendingOutbox().single()
        assertEquals("atomic-success", first.taskId)
        assertEquals(DurableTaskOutboxEntity.COMMAND_SCHEDULE_TASK, first.command)
        assertTrue(store.markOutboxDispatched(first.eventId))
        assertTrue(store.pendingOutbox().isEmpty())
        assertFalse(store.markOutboxDispatched(first.eventId))
        assertEquals(1, database.durableTaskDao().taskCount())
    }

    @Test
    fun staleWriterIsRejectedByStateVersionCasWithoutChangingCommittedPayload() {
        val source = File(directory, "cas-legacy.json")
        val initial = task("cas-task")
        source.writeText(DurableTaskJsonCodec().encode(listOf(initial)))
        val store = DurableTaskRoomStore(database)
        store.importLegacyJsonAndLoad(source)

        val committed = initial.copy(
            stateVersion = 1L,
            progressMessage = "writer-one",
            updatedAtMs = initial.updatedAtMs + 1L,
        )
        store.persist(committed, expectedStateVersion = 0L)

        val stale = initial.copy(
            stateVersion = 1L,
            progressMessage = "stale-writer",
            updatedAtMs = initial.updatedAtMs + 2L,
        )
        assertTrue(runCatching {
            store.persist(stale, expectedStateVersion = 0L)
        }.isFailure)

        val loaded = store.importLegacyJsonAndLoad(source).tasks.single()
        assertEquals(1L, loaded.stateVersion)
        assertEquals("writer-one", loaded.progressMessage)
    }

    @Test
    fun canonicalEventTaskTransitionAndProjectionOutboxCommitAtomicallyAndDeduplicate() {
        val id = "canonical-atomic"
        val initial = task(id)
        DurableTaskRoomStore(database).persist(initial)
        val repository = TaskEventRepository(database)
        val event = canonical(id, "event-atomic", at = initial.updatedAtMs + 10L)

        val inserted = repository.append(event, "RUNNING")
        assertTrue(inserted is TaskEventRepository.AppendResult.Inserted)
        val row = database.durableTaskDao().task(id)!!
        val restored = DurableTaskJsonCodec().decode(row.payloadJson).single()
        assertEquals(DurableTaskStatus.RUNNING, restored.status)
        assertEquals(1L, restored.stateVersion)
        assertEquals(1, database.durableTaskDao().events(id).count { it.source == DurableTaskEventEntity.SOURCE_CANONICAL })
        assertEquals(DurableTaskOutboxEntity.COMMAND_PROJECT_CANONICAL_EVENT,
            database.durableTaskDao().outboxEvent(event.eventId)?.command)

        assertTrue(repository.append(event, "RUNNING") is TaskEventRepository.AppendResult.Duplicate)
        assertTrue(repository.append(event.copy(payloadPreview = "different")) is TaskEventRepository.AppendResult.Conflict)
        assertEquals(1, database.durableTaskDao().events(id).count { it.source == DurableTaskEventEntity.SOURCE_CANONICAL })
    }

    @Test
    fun injectedFailureBeforeCanonicalCommitRollsBackTaskEventAndOutboxTogether() {
        val id = "canonical-rollback"
        val initial = task(id)
        DurableTaskRoomStore(database).persist(initial)
        val event = canonical(id, "event-rollback", at = initial.updatedAtMs + 10L)
        val repository = TaskEventRepository(database, beforeCommit = {
            throw IllegalStateException("simulated crash before canonical transaction commit")
        })

        assertTrue(runCatching { repository.append(event, "RUNNING") }.isFailure)
        assertNull(database.durableTaskDao().eventById(event.eventId))
        assertNull(database.durableTaskDao().outboxEvent(event.eventId))
        val after = database.durableTaskDao().task(id)!!
        assertEquals(initial.stateVersion, after.stateVersion)
        assertEquals(initial.status.name, after.status)
        // Persistence normalizes the aggregate identity even when this fixture
        // omits the optional missionId; compare with that committed snapshot.
        val normalizedInitial = initial.copy(missionId = id)
        assertEquals(DurableTaskJsonCodec().encode(listOf(normalizedInitial)), after.payloadJson)
    }

    @Test
    fun projectionCrashBeforeOutboxAckRetriesWithoutDuplicateAndReadModelCanBeRebuilt() = kotlinx.coroutines.runBlocking {
        val id = "canonical-rebuild"
        val initial = task(id)
        DurableTaskRoomStore(database).persist(initial)
        val repository = TaskEventRepository(database)
        val first = canonical(id, "event-rebuild-1", at = initial.updatedAtMs + 10L)
        val second = canonical(id, "event-rebuild-2", at = initial.updatedAtMs + 20L)
        repository.append(first)
        repository.append(second)

        runDatabase = Room.inMemoryDatabaseBuilder(context, AgentRunDatabase::class.java)
            .allowMainThreadQueries()
            .addMigrations(AgentRunDatabase.MIGRATION_1_2, AgentRunDatabase.MIGRATION_2_3, AgentRunDatabase.MIGRATION_3_4)
            .build()
        AgentRunStore.attachDatabaseForTests(runDatabase)
        val crashOnce = java.util.concurrent.atomic.AtomicBoolean(true)
        val projector = TaskEventProjector(repository) {
            if (crashOnce.compareAndSet(true, false)) throw IllegalStateException("simulated crash after read-model commit")
        }

        assertFalse(projector.projectCanonical(repository.event(first.eventId)!!))
        assertEquals(DurableTaskOutboxEntity.STATE_PENDING,
            database.durableTaskDao().outboxEvent(first.eventId)?.state)
        assertTrue(projector.projectCanonical(repository.event(first.eventId)!!))
        val afterRetry = AgentRunStore.pageCanonicalEvents(id, limit = 20)
        assertEquals(1, afterRetry.count { it.eventId == first.eventId })
        assertTrue(database.durableTaskDao().outboxEvent(first.eventId)!!.state == DurableTaskOutboxEntity.STATE_DISPATCHED)

        AgentRunStore.clearCanonicalProjection(id)
        assertEquals(2, projector.rebuildTask(id))
        val rebuilt = AgentRunStore.pageCanonicalEvents(id, limit = 20)
        assertEquals(listOf(first.eventId, second.eventId), rebuilt.map { it.eventId })
        assertEquals(2L, AgentRunStore.projectionCursor(id)?.lastSequence)
    }

    @Test
    fun lateNonTerminalCanonicalEventCannotReopenCompletedRun() = kotlinx.coroutines.runBlocking {
        val id = "canonical-terminal"
        val startAt = 1_700_000_000_100L
        DurableTaskRoomStore(database).persist(task(id))
        val repository = TaskEventRepository(database)
        val start = canonical(id, "terminal-start", startAt).copy(eventType = "execution.execution_started", taskRunId = "run-terminal")
        val completed = canonical(id, "terminal-complete", startAt + 1).copy(eventType = "execution.completed", taskRunId = "run-terminal")
        val late = canonical(id, "terminal-late", startAt + 2).copy(eventType = "execution.execution_started", taskRunId = "run-terminal")
        repository.append(start, "RUNNING")
        repository.append(completed, "COMPLETED")
        repository.append(late)

        runDatabase = Room.inMemoryDatabaseBuilder(context, AgentRunDatabase::class.java)
            .allowMainThreadQueries()
            .addMigrations(AgentRunDatabase.MIGRATION_1_2, AgentRunDatabase.MIGRATION_2_3, AgentRunDatabase.MIGRATION_3_4)
            .build()
        AgentRunStore.attachDatabaseForTests(runDatabase)
        TaskEventProjector(repository).rebuildTask(id)

        val run = runDatabase!!.runDao().runById("canonical:$id:run-terminal")!!
        assertEquals("COMPLETED", run.status)
        assertEquals(3L, run.lastCanonicalSequence)
        assertEquals(3, AgentRunStore.pageCanonicalRunEvents(id, "run-terminal", limit = 10).size)
    }

    @Test
    fun canonicalParentMustExistAndBelongToSameTaskAndRun() {
        val taskA = "canonical-parent-a"
        val taskB = "canonical-parent-b"
        DurableTaskRoomStore(database).persist(task(taskA))
        DurableTaskRoomStore(database).persist(task(taskB))
        val repository = TaskEventRepository(database)
        val parent = canonical(taskA, "parent-event", 1_700_000_000_100L)
            .copy(taskRunId = "parent-run")
        assertTrue(repository.append(parent) is TaskEventRepository.AppendResult.Inserted)

        val child = canonical(taskA, "child-event", 1_700_000_000_101L)
            .copy(taskRunId = "parent-run", parentId = parent.eventId)
        assertTrue(repository.append(child) is TaskEventRepository.AppendResult.Inserted)

        val missing = child.copy(eventId = "missing-parent-child", parentId = "not-yet-written")
        assertTrue(repository.append(missing) is TaskEventRepository.AppendResult.InvalidParent)

        val crossTask = child.copy(taskId = taskB, eventId = "cross-task-child")
        assertTrue(repository.append(crossTask) is TaskEventRepository.AppendResult.InvalidParent)

        val crossRun = child.copy(taskRunId = "other-run", eventId = "cross-run-child")
        assertTrue(repository.append(crossRun) is TaskEventRepository.AppendResult.InvalidParent)

        val taskScopedParent = canonical(taskA, "task-scoped-parent", 1_700_000_000_102L)
        assertTrue(repository.append(taskScopedParent) is TaskEventRepository.AppendResult.Inserted)
        val runChildOfTaskScopedParent = canonical(taskA, "run-child-of-task-parent", 1_700_000_000_103L)
            .copy(taskRunId = "parent-run", parentId = taskScopedParent.eventId)
        assertTrue(repository.append(runChildOfTaskScopedParent) is TaskEventRepository.AppendResult.InvalidParent)
        val taskChildOfRunScopedParent = canonical(taskA, "task-child-of-run-parent", 1_700_000_000_104L)
            .copy(parentId = parent.eventId)
        assertTrue(repository.append(taskChildOfRunScopedParent) is TaskEventRepository.AppendResult.InvalidParent)

        assertEquals(null, repository.event(missing.eventId))
        assertEquals(null, repository.event(crossTask.eventId))
        assertEquals(null, repository.event(crossRun.eventId))
        assertEquals(null, repository.event(runChildOfTaskScopedParent.eventId))
        assertEquals(null, repository.event(taskChildOfRunScopedParent.eventId))
    }

    @Test
    fun historicalTimeRangeUsesStableSequenceAndEventIdCursorWithoutDuplicates() {
        val id = "canonical-pagination"
        DurableTaskRoomStore(database).persist(task(id))
        val repository = TaskEventRepository(database)
        repeat(5) { index ->
            repository.append(canonical(id, "page-event-$index", at = 1_700_000_000_100L))
        }

        val firstPage = repository.pageTimeRange(id, 1_700_000_000_000L, 1_700_000_001_000L, limit = 2)
        val secondPage = repository.pageTimeRange(
            id, 1_700_000_000_000L, 1_700_000_001_000L, after = firstPage.nextCursor, limit = 2,
        )
        val thirdPage = repository.pageTimeRange(
            id, 1_700_000_000_000L, 1_700_000_001_000L, after = secondPage.nextCursor, limit = 2,
        )
        val ids = firstPage.events + secondPage.events + thirdPage.events
        assertEquals(5, ids.size)
        assertEquals(5, ids.map { it.eventId }.toSet().size)
        assertEquals((1L..5L).toList(), ids.map { it.sequence })
    }

    @Test
    fun taskRunAndTypeQueriesUseStableKeysetPositions() {
        val id = "canonical-keysets"
        DurableTaskRoomStore(database).persist(task(id))
        val repository = TaskEventRepository(database)
        val events = listOf(
            canonical(id, "keyset-1", 1_700_000_000_100L).copy(taskRunId = "run-a", eventType = "task.step_started"),
            canonical(id, "keyset-2", 1_700_000_000_101L).copy(taskRunId = "run-b", eventType = "task.step_started"),
            canonical(id, "keyset-3", 1_700_000_000_102L).copy(taskRunId = "run-a", eventType = "task.step_completed"),
        )
        events.forEach { repository.append(it) }

        val runPage = repository.pageRun(id, "run-a", limit = 1)
        val runNext = repository.pageRun(id, "run-a", after = runPage.nextCursor, limit = 1)
        assertEquals(listOf(1L, 3L), (runPage.events + runNext.events).mapNotNull { it.sequence })

        val typePage = repository.pageType(id, "task.step_started", limit = 1)
        val typeNext = repository.pageType(id, "task.step_started", after = typePage.nextCursor, limit = 1)
        assertEquals(listOf("keyset-1", "keyset-2"), (typePage.events + typeNext.events).map { it.eventId })
        assertEquals(2, repository.pageTask(id, limit = 2).events.size)
    }

    private fun canonical(taskId: String, eventId: String, at: Long) = CanonicalTaskEvent(
        eventId = eventId,
        eventType = "task.event_recorded",
        taskId = taskId,
        occurredAt = at,
        recordedAt = at,
        payloadPreview = "safe-$eventId",
    )

    @Test
    fun eventJournalAppendsIdempotentlyAndCompactsAfterTimelineWindowEviction() {
        val store = DurableTaskRoomStore(database)
        val id = "journal-window"
        val initial = task(id).copy(
            timeline = (0 until 400).map { index ->
                TaskTimelineEvent(
                    type = TaskTimelineEventType.STEP_PROGRESS,
                    summary = "event-$index",
                    recordedAtMs = index.toLong(),
                )
            }
        )

        store.persist(initial)
        store.persist(initial)
        assertEquals(400, database.durableTaskDao().events(id).size)
        val canonicalRepository = TaskEventRepository(database)
        val governingEvent = canonical(id, "journal-window-canonical", at = 400L)
        assertTrue(canonicalRepository.append(governingEvent) is TaskEventRepository.AppendResult.Inserted)

        val compacted = initial.appendTimeline(
            TaskTimelineEvent(
                type = TaskTimelineEventType.TASK_COMPLETED,
                summary = "event-400",
                recordedAtMs = 400L,
            )
        )
        store.persist(compacted)

        val journal = database.durableTaskDao().legacyTimelineEvents(id)
        assertEquals(400, journal.size)
        assertEquals("event-1", journal.first().summary)
        assertEquals("event-400", journal.last().summary)
        assertEquals((0 until 400).map { it.toLong() }, journal.map { it.sequence })
        assertEquals("journal-window-canonical", canonicalRepository.event("journal-window-canonical")?.eventId)

        // Retrying the compacted snapshot must not duplicate or corrupt rows.
        store.persist(compacted)
        assertEquals(journal, database.durableTaskDao().legacyTimelineEvents(id))
        assertEquals("journal-window-canonical", canonicalRepository.event("journal-window-canonical")?.eventId)
    }

    @Test
    fun corruptOrFutureJsonIsRejectedWithoutMarkerOrSourceMutation() {
        listOf("{broken", "{\"schemaVersion\":999,\"tasks\":[]}").forEachIndexed { index, contents ->
            val isolatedDatabase = Room.inMemoryDatabaseBuilder(context, AiriDatabase::class.java)
                .allowMainThreadQueries()
                .addMigrations(*AiriDatabase.migrations())
                .build()
            val source = File(directory, "invalid-$index.json").apply { writeText(contents) }
            try {
                assertTrue(runCatching { DurableTaskRoomStore(isolatedDatabase).importLegacyJsonAndLoad(source) }.isFailure)
                assertEquals(0, isolatedDatabase.durableTaskDao().taskCount())
                assertEquals(null, isolatedDatabase.durableTaskDao().importRecord(DurableTaskRoomStore.LEGACY_IMPORT_ID))
                assertTrue(source.exists())
                assertEquals(contents, source.readText())
            } finally {
                isolatedDatabase.close()
            }
        }
    }

    private fun task(id: String) = DurableTask(
        id = id,
        title = "Room migration fixture",
        description = "A task used by durable storage instrumentation tests",
        agentId = "test-agent",
        input = "safe test input",
        queuedAtMs = 1_700_000_000_000L,
        updatedAtMs = 1_700_000_000_000L,
    )

    private fun richTask(id: String): DurableTask {
        val base = task(id)
        val runId = "run-$id"
        val stepId = "step-$id"
        return base.copy(
            missionId = "mission-$id",
            status = DurableTaskStatus.RUNNING,
            startedAtMs = 1_700_000_000_000L,
            currentRunId = runId,
            currentStepId = stepId,
            runs = listOf(
                TaskRun(
                    id = runId,
                    taskId = id,
                    missionId = "mission-$id",
                    startedAtMs = 1_700_000_000_000L,
                    status = TaskRunStatus.RUNNING,
                )
            ),
            plan = listOf(
                TaskPlanStep(
                    id = stepId,
                    title = "Run durable CI",
                    runId = runId,
                    status = TaskStepStatus.WAITING_EXTERNAL,
                    startedAtMs = 1_700_000_000_000L,
                )
            ),
            externalOperations = listOf(
                ExternalOperation(
                    operationId = "operation-$id",
                    taskId = id,
                    runId = runId,
                    stepId = stepId,
                    externalProvider = "fake-ci",
                    externalReferenceId = "job-123",
                    startedAt = 1_700_000_000_000L,
                    nextPollAt = 1_700_000_060_000L,
                )
            ),
            operations = listOf(
                DurableOperation(
                    operationId = "operation-$id",
                    taskId = id,
                    runId = runId,
                    stepId = stepId,
                    actionId = "calendar.create",
                    idempotencyKey = "$id:$runId:calendar.create",
                    payloadSha256 = "payload-sha256",
                    provider = "calendar",
                    preparedAtMs = 1_700_000_000_000L,
                )
            ),
            timeline = listOf(
                TaskTimelineEvent(
                    type = TaskTimelineEventType.EXTERNAL_OPERATION_STARTED,
                    summary = "External CI started",
                    runId = runId,
                    stepId = stepId,
                    recordedAtMs = 1_700_000_000_000L,
                )
            ),
        )
    }
}
