package com.airi.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.junit.Test
import java.io.File

class ExecutionTraceArchiveTest {

    private fun put(messageId: Long, events: List<ExecutionTraceEvent>, epoch: Long = ExecutionTraceArchive.captureWriteEpoch()) =
        ExecutionTraceArchive.put(messageId, events, epoch)

    @Test
    fun eventJson_roundTripsEveryField() {
        val event = ExecutionTraceEvent(
            executionId = "exec-1",
            sequence = 3,
            timestampMs = 99L,
            kind = ExecutionTraceKind.TOOL_FAILED,
            summary = "failed",
            detail = "code=io",
            actionId = "a1",
            durationMs = 12L,
            errorCode = "io",
            sessionId = "s1",
            machineTag = "tool_call",
            parentId = "p1",
            inputParams = mapOf("query" to "safe value"),
            taskId = "task-1",
            runId = "run-2",
            stepId = "step-3",
            messageId = 44L,
        )
        assertEquals(event, ExecutionTraceArchive.eventFromJson(ExecutionTraceArchive.eventToJson(event)))
    }

    @Test
    fun archiveCanonicalizesDuplicateAndOutOfOrderEventsAfterProcessDeath() {
        val file = File.createTempFile("execution_trace_archive_rebuild", ".json").apply { deleteOnExit() }
        val duplicate = ExecutionTraceEvent(
            executionId = "exec-rebuild",
            sequence = 1,
            timestampMs = 20L,
            kind = ExecutionTraceKind.TOOL_COMPLETED,
            summary = "completed",
            taskId = "task-1",
            runId = "run-1",
            stepId = "step-1",
            messageId = 9L,
        )
        val first = duplicate.copy(
            sequence = 0,
            timestampMs = 10L,
            kind = ExecutionTraceKind.TOOL_STARTED,
            summary = "started",
        )

        ExecutionTraceArchive.attach(file)
        put(9L, listOf(duplicate, first, duplicate))
        assertEquals(listOf(0L, 1L), ExecutionTraceArchive.getAll(listOf(9L)).getValue(9L).map { it.sequence })

        // Reattach only after the asynchronous atomic write is observably complete.
        val deadline = System.currentTimeMillis() + 5_000L
        var persisted = false
        while (!persisted && System.currentTimeMillis() < deadline) {
            persisted = runCatching {
                val records = JSONArray(file.readText())
                (0 until records.length()).any { records.getJSONObject(it).getLong("messageId") == 9L }
            }.getOrDefault(false)
            if (!persisted) Thread.sleep(10L)
        }
        assertTrue("archive writer did not persist message 9", persisted)
        // Reattach simulates a new process; the persisted source remains canonical.
        ExecutionTraceArchive.attach(file)
        val rebuilt = ExecutionTraceArchive.getAll(listOf(9L)).getValue(9L)
        assertEquals(listOf("task-1", "task-1"), rebuilt.map { it.taskId })
        assertEquals(listOf("step-1", "step-1"), rebuilt.map { it.stepId })
        assertEquals(listOf(0L, 1L), rebuilt.map { it.sequence })
    }

    @Test
    fun clearRemovesBackupAndTempCopiesOfDeletedTraces() {
        val dir = java.nio.file.Files.createTempDirectory("trace-archive-clear").toFile()
        try {
            val file = File(dir, "execution_trace_archive.json")
            val event = ExecutionTraceEvent("exec-clear", 1, 1L, ExecutionTraceKind.PLANNING, summary = "plan", sessionId = "s")
            ExecutionTraceArchive.attach(file)
            put(1L, listOf(event))
            val firstWriteDeadline = System.currentTimeMillis() + 5_000L
            var firstWriteCompleted = false
            while (!firstWriteCompleted && System.currentTimeMillis() < firstWriteDeadline) {
                firstWriteCompleted = runCatching { file.readText().contains("exec-clear") }.getOrDefault(false)
                if (!firstWriteCompleted) Thread.sleep(10L)
            }
            assertTrue("first archive generation should be persisted before the next write", firstWriteCompleted)

            put(2L, listOf(event.copy(executionId = "exec-clear-2")))
            val deadline = System.currentTimeMillis() + 5_000L
            // Wait for the second generation too, so its backup is guaranteed to contain the first.
            var secondWriteCompleted = false
            while (!secondWriteCompleted && System.currentTimeMillis() < deadline) {
                secondWriteCompleted = runCatching { file.readText().contains("exec-clear-2") }.getOrDefault(false)
                if (!secondWriteCompleted) Thread.sleep(10L)
            }
            assertTrue("second archive generation should be persisted before clear()", secondWriteCompleted)
            assertTrue("second write should preserve the prior generation as a backup", File(dir, "execution_trace_archive.json.bak").exists())
            File(dir, "execution_trace_archive.json.tmp").writeText("interrupted")

            ExecutionTraceArchive.clear()

            assertTrue(!file.exists())
            assertTrue(!File(dir, "execution_trace_archive.json.bak").exists())
            assertTrue(!File(dir, "execution_trace_archive.json.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lateProducerFromBeforeAccountWipeCannotRestoreDeletedTrace() {
        val dir = java.nio.file.Files.createTempDirectory("trace-archive-wipe-epoch").toFile()
        try {
            val file = File(dir, "execution_trace_archive.json")
            ExecutionTraceArchive.attach(file)
            val staleEpoch = ExecutionTraceArchive.captureWriteEpoch()
            ExecutionTraceArchive.clear()

            val freshEvent = ExecutionTraceEvent("exec-new", 1, 2L, ExecutionTraceKind.COMPLETED, summary = "new session")
            put(2L, listOf(freshEvent))
            val deadline = System.currentTimeMillis() + 5_000L
            while (!file.exists() && System.currentTimeMillis() < deadline) Thread.sleep(10L)
            assertTrue("new-session trace should still be writable after the wipe", file.exists())

            val staleEvent = ExecutionTraceEvent("exec-deleted", 1, 1L, ExecutionTraceKind.COMPLETED, summary = "deleted account")
            put(1L, listOf(staleEvent), staleEpoch)

            assertEquals(mapOf(2L to listOf(freshEvent)), ExecutionTraceArchive.getAll(listOf(1L, 2L)))
            assertTrue("stale producer must not append deleted trace content", !file.readText().contains("exec-deleted"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun clearWinsAgainstWriteQueuedBeforeTheWipe() {
        val dir = java.nio.file.Files.createTempDirectory("trace-archive-queued-clear").toFile()
        try {
            val file = File(dir, "execution_trace_archive.json")
            ExecutionTraceArchive.attach(file)
            val event = ExecutionTraceEvent("exec-queued", 1, 1L, ExecutionTraceKind.COMPLETED, summary = "pre-wipe")
            put(1L, listOf(event))

            ExecutionTraceArchive.clear()

            assertFalse("a previously submitted write must not recreate the cleared archive", file.exists())
            assertEquals(emptyMap<Long, List<ExecutionTraceEvent>>(), ExecutionTraceArchive.getAll(listOf(1L)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun eventJson_keepsNullOptionalFieldsNull() {
        val event = ExecutionTraceEvent("e", 1, 1L, ExecutionTraceKind.PLANNING, summary = "plan")
        assertEquals(event, ExecutionTraceArchive.eventFromJson(ExecutionTraceArchive.eventToJson(event)))
    }

    @Test
    fun archive_survivesReattachmentAndLoadsByMessageId() {
        val file = File.createTempFile("execution_trace_archive", ".json").apply { deleteOnExit() }
        val event = ExecutionTraceEvent(
            executionId = "exec-persisted",
            sequence = 1,
            timestampMs = 123L,
            kind = ExecutionTraceKind.TOOL_COMPLETED,
            summary = "saved",
            sessionId = "session-1",
        )

        ExecutionTraceArchive.attach(file)
        put(42L, listOf(event))

        val deadline = System.currentTimeMillis() + 5_000L
        while (file.length() == 0L && System.currentTimeMillis() < deadline) Thread.sleep(10L)
        assertTrue("archive writer did not create the persisted snapshot", file.length() > 0L)

        ExecutionTraceArchive.attach(file)
        assertEquals(mapOf(42L to listOf(event)), ExecutionTraceArchive.getAll(listOf(42L)))
        assertEquals(emptyMap<Long, List<ExecutionTraceEvent>>(), ExecutionTraceArchive.getAll(listOf(99L)))
    }

    @Test
    fun corruptArchiveDoesNotPublishPartiallyParsedEntries() {
        val file = File.createTempFile("execution_trace_archive_corrupt", ".json").apply {
            writeText("[{\"messageId\":1,\"events\":[]},{\"messageId\":2")
            deleteOnExit()
        }

        ExecutionTraceArchive.attach(file)

        assertEquals(emptyMap<Long, List<ExecutionTraceEvent>>(), ExecutionTraceArchive.getAll(listOf(1L, 2L)))
    }

    @Test
    fun corruptPrimary_recoversValidatedBackupWithoutPublishingPartialData() {
        val file = File.createTempFile("execution_trace_archive_backup", ".json").apply { deleteOnExit() }
        val backup = File(file.parentFile, file.name + ".bak").apply { deleteOnExit() }
        val event = ExecutionTraceEvent("exec-backup", 1, 10L, ExecutionTraceKind.COMPLETED, summary = "backup")
        backup.writeText("[{\"messageId\":7,\"events\":[${ExecutionTraceArchive.eventToJson(event)}] }]")
        file.writeText("[{\"messageId\":7")

        ExecutionTraceArchive.attach(file)

        assertEquals(mapOf(7L to listOf(event)), ExecutionTraceArchive.getAll(listOf(7L)))
        assertTrue("recovered primary archive should be valid", file.readText().startsWith("["))
    }

    @Test
    fun validArchive_isPreferredOverStaleTemporaryFile() {
        val file = File.createTempFile("execution_trace_archive_temp", ".json").apply { deleteOnExit() }
        val temp = File(file.parentFile, file.name + ".tmp").apply { deleteOnExit() }
        val primary = ExecutionTraceEvent("exec-primary", 1, 1L, ExecutionTraceKind.COMPLETED, summary = "primary")
        val stale = ExecutionTraceEvent("exec-stale", 1, 2L, ExecutionTraceKind.COMPLETED, summary = "stale")
        file.writeText("[{\"messageId\":1,\"events\":[${ExecutionTraceArchive.eventToJson(primary)}]}]")
        temp.writeText("[{\"messageId\":2,\"events\":[${ExecutionTraceArchive.eventToJson(stale)}]}]")

        ExecutionTraceArchive.attach(file)

        assertEquals(mapOf(1L to listOf(primary)), ExecutionTraceArchive.getAll(listOf(1L, 2L)))
    }

    @Test
    fun deleteMessageAndSession_removeOnlyOwnedTraces() {
        val file = File.createTempFile("execution_trace_archive_delete", ".json").apply { deleteOnExit() }
        val first = ExecutionTraceEvent("exec-1", 1, 1L, ExecutionTraceKind.COMPLETED, summary = "one", sessionId = "session-a")
        val second = ExecutionTraceEvent("exec-2", 1, 2L, ExecutionTraceKind.COMPLETED, summary = "two", sessionId = "session-b")
        val third = ExecutionTraceEvent("exec-3", 1, 3L, ExecutionTraceKind.COMPLETED, summary = "three", sessionId = "session-a")

        ExecutionTraceArchive.attach(file)
        put(1L, listOf(first))
        put(2L, listOf(second))
        put(3L, listOf(third))
        ExecutionTraceArchive.deleteMessage(2L)
        ExecutionTraceArchive.deleteSession("session-a")

        assertEquals(emptyMap<Long, List<ExecutionTraceEvent>>(), ExecutionTraceArchive.getAll(listOf(1L, 2L, 3L)))
    }

    @Test
    fun maxMessagesEvictsOldestMessageWithoutMixingSessions() {
        val file = File.createTempFile("execution_trace_archive_limit", ".json").apply { deleteOnExit() }
        val previousLimit = ExecutionTraceArchive.maxMessages
        try {
            ExecutionTraceArchive.maxMessages = 2
            ExecutionTraceArchive.attach(file)
            put(1L, listOf(ExecutionTraceEvent("e1", 1, 1L, ExecutionTraceKind.COMPLETED, summary = "one", sessionId = "a")))
            put(2L, listOf(ExecutionTraceEvent("e2", 1, 2L, ExecutionTraceKind.COMPLETED, summary = "two", sessionId = "b")))
            put(3L, listOf(ExecutionTraceEvent("e3", 1, 3L, ExecutionTraceKind.COMPLETED, summary = "three", sessionId = "c")))

            val retained = ExecutionTraceArchive.getAll(listOf(1L, 2L, 3L))
            assertEquals(setOf(2L, 3L), retained.keys)
            assertEquals("b", retained.getValue(2L).single().sessionId)
            assertEquals("c", retained.getValue(3L).single().sessionId)
        } finally {
            ExecutionTraceArchive.maxMessages = previousLimit
        }
    }

    @Test
    fun perSessionLimitDropsOldestOfThatSessionOnly() {
        val file = File.createTempFile("execution_trace_archive", ".json").apply { deleteOnExit() }
        val previousSession = ExecutionTraceArchive.maxMessagesPerSession
        val previousGlobal = ExecutionTraceArchive.maxMessages
        try {
            ExecutionTraceArchive.maxMessages = 50
            ExecutionTraceArchive.maxMessagesPerSession = 2
            ExecutionTraceArchive.attach(file)
            fun trace(id: Long, session: String) =
                listOf(ExecutionTraceEvent("e$id", 1, id, ExecutionTraceKind.COMPLETED, summary = "event-$id", sessionId = session))
            put(1L, trace(1L, "busy"))
            put(2L, trace(2L, "quiet"))
            put(3L, trace(3L, "busy"))
            put(4L, trace(4L, "busy"))

            val retained = ExecutionTraceArchive.getAll(listOf(1L, 2L, 3L, 4L))
            assertEquals(setOf(2L, 3L, 4L), retained.keys)
        } finally {
            ExecutionTraceArchive.maxMessagesPerSession = previousSession
            ExecutionTraceArchive.maxMessages = previousGlobal
        }
    }
}
