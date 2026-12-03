package com.airi.assistant.migration

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceMigrationCoordinatorTest {
    @Test
    fun `local deletion happens only after matching server confirmation`() = runTest {
        var deleted = false
        val remote = FakeRemote(confirmationHashFromBegin = true)
        val coordinator = WorkspaceMigrationCoordinator(remote, LocalMigrationStore { _, _ -> deleted = true }, batchSize = 1)
        val result = coordinator.migrate("local-a", "project-a", listOf(item("file-1")), "run-1")
        assertTrue(result is MigrationResult.Completed)
        assertTrue(deleted)
        assertEquals(1, remote.calls)
    }

    @Test
    fun `confirmation mismatch keeps local data`() = runTest {
        var deleted = false
        val remote = FakeRemote(confirmationHashFromBegin = false)
        val result = WorkspaceMigrationCoordinator(remote, LocalMigrationStore { _, _ -> deleted = true })
            .migrate("local-a", "project-a", listOf(item("file-1")), "run-2")
        assertTrue(result is MigrationResult.Conflict)
        assertFalse(deleted)
    }

    @Test
    fun `resume starts from server cursor and does not resend completed batch`() = runTest {
        var deleted = false
        val remote = FakeRemote(confirmationHashFromBegin = true, initialCursor = 1)
        val result = WorkspaceMigrationCoordinator(remote, LocalMigrationStore { _, _ -> deleted = true }, batchSize = 1)
            .migrate("local-a", "project-a", listOf(item("file-1"), item("task-1")), "run-3")
        assertTrue(result is MigrationResult.Completed)
        assertEquals(listOf(1), remote.pushedCursors)
        assertTrue(deleted)
    }

    private fun item(id: String) = LocalMigrationItem(
        kind = if (id.startsWith("file")) MigrationKind.FILE else MigrationKind.TASK,
        id = id,
        payload = linkedMapOf("id" to id, "value" to "safe"),
        updatedAtMs = 10L,
    )

    private class FakeRemote(
        private val confirmationHashFromBegin: Boolean,
        private val initialCursor: Int = 0,
    ) : WorkspaceMigrationRemote {
        var calls = 0
        val pushedCursors = mutableListOf<Int>()
        private var snapshotHash = ""

        override suspend fun claimLink(localWorkspaceId: String, serverProjectId: String, idempotencyKey: String) =
            MigrationLink("link", serverProjectId, localWorkspaceId)

        override suspend fun begin(localWorkspaceId: String, serverProjectId: String, idempotencyKey: String, snapshotHash: String, manifest: List<MigrationManifestItem>): MigrationSession {
            this.snapshotHash = snapshotHash
            return MigrationSession("migration", snapshotHash, initialCursor, manifest.size)
        }

        override suspend fun push(migrationId: String, cursor: Int, batchId: String, items: List<MigrationPayload>): MigrationPushResult {
            calls++
            pushedCursors += cursor
            return MigrationPushResult(migrationId, cursor + items.size)
        }

        override suspend fun complete(migrationId: String): MigrationCompletion =
            MigrationCompletion(migrationId, "COMPLETED", if (confirmationHashFromBegin) snapshotHash else "0".repeat(64))
    }
}
