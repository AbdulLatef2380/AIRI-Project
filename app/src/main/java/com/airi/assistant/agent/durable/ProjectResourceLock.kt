package com.airi.assistant.agent.durable

import java.io.Closeable
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.security.MessageDigest

/**
 * Cross-process, OS-managed exclusive lock for a project being modified by an agent.
 * Locks are advisory: every writer must acquire one before writing. The OS releases
 * the lock if its process dies, so a stale lock file never prevents future work.
 * Read-only work should not acquire this lock and can therefore run concurrently.
 */
class ProjectResourceLock private constructor(
    private val file: RandomAccessFile,
    private val channel: FileChannel,
    private val lock: FileLock,
) : Closeable {
    override fun close() {
        try {
            lock.release()
        } finally {
            try { channel.close() } finally { file.close() }
        }
    }

    companion object {
        /** Attempts to acquire an exclusive project lock without waiting. */
        fun tryAcquire(
            lockDirectory: java.io.File,
            projectId: String,
            taskId: String? = null,
            runId: String? = null,
        ): ProjectResourceLock? {
            require(projectId.isNotBlank()) { "projectId must not be blank" }
            if (!lockDirectory.exists() && !lockDirectory.mkdirs()) {
                throw IllegalStateException("Could not create project lock directory")
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(projectId.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val file = RandomAccessFile(java.io.File(lockDirectory, "$digest.lck"), "rw")
            val channel = file.channel
            return try {
                val lock = try { channel.tryLock() } catch (_: OverlappingFileLockException) { null }
                if (lock == null) {
                    channel.close()
                    file.close()
                    null
                } else {
                    val identity = listOf(projectId, taskId.orEmpty(), runId.orEmpty())
                        .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }
                    file.setLength(0)
                    file.write(identity.toByteArray(Charsets.UTF_8))
                    file.fd.sync()
                    ProjectResourceLock(file, channel, lock)
                }
            } catch (failure: Throwable) {
                runCatching { channel.close() }
                runCatching { file.close() }
                throw failure
            }
        }
    }
}
