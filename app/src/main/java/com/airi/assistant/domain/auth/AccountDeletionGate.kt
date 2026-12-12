package com.airi.assistant.domain.auth

import android.content.Context
import java.io.File
import java.util.Properties
import java.util.UUID

/**
 * Persistent, fail-closed deletion fence shared by sync and account deletion.
 * It deliberately lives outside SharedPreferences because the deletion workflow
 * wipes that directory as one of its local cleanup steps.
 */
class AccountDeletionGate(context: Context) {
    enum class Phase { IDLE, IN_PROGRESS, REMOTE_CONFIRMED, COMPLETED }

    private val file = File(context.applicationContext.noBackupFilesDir, FILE_NAME)
    private val lock = Any()

    val phase: Phase
        get() = synchronized(lock) { read().phase }

    val requestId: String?
        get() = synchronized(lock) { read().requestId }

    val isBlocked: Boolean
        get() = phase != Phase.IDLE

    /** Creates or reuses the durable request identity for an in-flight deletion. */
    fun begin(): String = synchronized(lock) {
        val current = read()
        val id = current.requestId?.takeIf(::isSafeId) ?: UUID.randomUUID().toString()
        if (current.phase == Phase.REMOTE_CONFIRMED || current.phase == Phase.COMPLETED) {
            return@synchronized id
        }
        write(Phase.IN_PROGRESS, id, current.startedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis())
        id
    }

    fun markRemoteConfirmed() = synchronized(lock) {
        val current = read()
        write(Phase.REMOTE_CONFIRMED, current.requestId ?: UUID.randomUUID().toString(), current.startedAtMs)
    }

    fun markCompleted() = synchronized(lock) {
        val current = read()
        write(Phase.COMPLETED, current.requestId, current.startedAtMs)
    }

    /** Only an explicit user cancellation before server deletion may release the fence. */
    fun releaseBeforeRemoteDeletion() = synchronized(lock) {
        if (read().phase == Phase.IN_PROGRESS) file.delete()
    }

    private data class State(val phase: Phase, val requestId: String?, val startedAtMs: Long)

    private fun read(): State {
        if (!file.exists()) return State(Phase.IDLE, null, 0L)
        return runCatching {
            val properties = Properties()
            file.inputStream().use(properties::load)
            State(
                phase = runCatching { Phase.valueOf(properties.getProperty(KEY_PHASE)) }
                    .getOrDefault(Phase.IN_PROGRESS),
                requestId = properties.getProperty(KEY_REQUEST_ID)?.takeIf(::isSafeId),
                startedAtMs = properties.getProperty(KEY_STARTED_AT)?.toLongOrNull() ?: 0L,
            )
        }.getOrElse { State(Phase.IN_PROGRESS, null, 0L) }
    }

    private fun write(phase: Phase, requestId: String?, startedAtMs: Long) {
        file.parentFile?.mkdirs()
        val properties = Properties().apply {
            setProperty(KEY_PHASE, phase.name)
            requestId?.let { setProperty(KEY_REQUEST_ID, it) }
            setProperty(KEY_STARTED_AT, startedAtMs.toString())
        }
        val temporary = File(file.parentFile, "$FILE_NAME.tmp")
        temporary.outputStream().use { properties.store(it, "AIRI account deletion fence") }
        check(temporary.renameTo(file)) { "Could not persist account deletion fence" }
    }

    private fun isSafeId(value: String): Boolean =
        value.length in 1..128 && value.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    private companion object {
        const val FILE_NAME = "airi_account_deletion_fence.properties"
        const val KEY_PHASE = "phase"
        const val KEY_REQUEST_ID = "request_id"
        const val KEY_STARTED_AT = "started_at"
    }
}

/** Boundary used by deletion orchestration so sync cannot bypass the fence. */
interface AccountDeletionSyncBarrier {
    val isBlocked: Boolean
    suspend fun beginAndQuiesce()
    suspend fun finalizeRemoteDeletion()
    fun markCompleted()
}

object NoopAccountDeletionSyncBarrier : AccountDeletionSyncBarrier {
    override val isBlocked: Boolean = false
    override suspend fun beginAndQuiesce() = Unit
    override suspend fun finalizeRemoteDeletion() = Unit
    override fun markCompleted() = Unit
}
