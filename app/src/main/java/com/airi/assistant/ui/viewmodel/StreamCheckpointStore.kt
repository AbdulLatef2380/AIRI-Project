package com.airi.assistant.ui.viewmodel

import android.content.Context

/**
 * Audit 8.9: a reply that is still streaming lives only in memory. If the system kills the process
 * (user left the app during a long local generation), the whole reply was lost. This keeps the text
 * generated so far, rewritten every few seconds, and removes it as soon as the generation reaches
 * any normal ending. A checkpoint that is still present at the next start therefore means the
 * process died mid-reply, and [takeInterrupted] hands it back so it can be saved as a partial reply.
 */
class StreamCheckpointStore(context: Context) {

    data class Checkpoint(val generationId: Long, val sessionId: String, val projectId: String, val text: String)

    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private var lastSaveMs = 0L

    /** Writes the checkpoint at most every [MIN_INTERVAL_MS]. [text] is only evaluated when a write is due. */
    fun maybeSave(generationId: Long, sessionId: String, projectId: String, nowMs: Long, text: () -> String) {
        if (!StreamCheckpointPolicy.isDue(lastSaveMs, nowMs)) return
        lastSaveMs = nowMs
        val body = text()
        if (body.isBlank()) return
        prefs.edit()
            .putLong(K_GEN, generationId)
            .putString(K_SESSION, sessionId)
            .putString(K_PROJECT, projectId)
            .putString(K_TEXT, body.take(StreamCheckpointPolicy.MAX_CHARS))
            .apply()
    }

    /** Removes the checkpoint if it belongs to [generationId] (a newer generation's one is kept). */
    fun clearIfOwner(generationId: Long) {
        if (prefs.contains(K_GEN) && prefs.getLong(K_GEN, -1L) == generationId) clear()
        lastSaveMs = 0L
    }

    /** Reads and removes a checkpoint left by a process that died mid-reply. */
    fun takeInterrupted(): Checkpoint? {
        val text = prefs.getString(K_TEXT, null)
        val session = prefs.getString(K_SESSION, null)
        val result = if (!text.isNullOrBlank() && !session.isNullOrBlank()) {
            Checkpoint(prefs.getLong(K_GEN, -1L), session, prefs.getString(K_PROJECT, "").orEmpty(), text)
        } else null
        clear()
        return result
    }

    private fun clear() {
        prefs.edit().remove(K_GEN).remove(K_SESSION).remove(K_PROJECT).remove(K_TEXT).apply()
    }

    private companion object {
        const val FILE = "airi_stream_checkpoint"
        const val K_GEN = "generation_id"
        const val K_SESSION = "session_id"
        const val K_PROJECT = "project_id"
        const val K_TEXT = "text"
    }
}

/** Pure timing/size rules for [StreamCheckpointStore]. */
object StreamCheckpointPolicy {
    const val MIN_INTERVAL_MS = 3_000L
    const val MAX_CHARS = 200_000

    fun isDue(lastSaveMs: Long, nowMs: Long): Boolean = lastSaveMs == 0L || nowMs - lastSaveMs >= MIN_INTERVAL_MS
}
