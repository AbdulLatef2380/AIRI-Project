package com.airi.assistant.agent.durable

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ProjectResourceLockTest {
    @Test fun onlyOneWriterCanOwnSameProjectAndDifferentProjectsDoNotConflict() {
        val dir = Files.createTempDirectory("project-lock-test").toFile()
        val first = ProjectResourceLock.tryAcquire(dir, "project-a")
        assertNotNull(first)
        try {
            assertNull(ProjectResourceLock.tryAcquire(dir, "project-a"))
            val other = ProjectResourceLock.tryAcquire(dir, "project-b")
            assertNotNull(other)
            other.close()
        } finally { first.close() }
        assertNotNull(ProjectResourceLock.tryAcquire(dir, "project-a")).close()
    }

    @Test fun lockIsReacquirableAfterOwnerCloses() {
        val dir = Files.createTempDirectory("project-lock-test").toFile()
        val writer = ProjectResourceLock.tryAcquire(dir, "project")
        assertNotNull(writer)
        writer.close()
        assertNotNull(ProjectResourceLock.tryAcquire(dir, "project")).close()
    }
}
