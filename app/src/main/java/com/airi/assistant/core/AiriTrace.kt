package com.airi.assistant.core

import android.util.Log
import com.airi.assistant.ui.activity.ActivityEvent
import com.airi.assistant.ui.activity.ActivitySeverity
import kotlin.coroutines.cancellation.CancellationException

/**
 * Metadata-only execution trace. Filter with: `logcat -s AIRI_TRACE`.
 *
 * Uses Log.println on purpose: proguard-rules.pro strips Log.v/d/i from release
 * builds. Never pass prompts, replies, arguments, message/detail text or keys.
 */
object AiriTrace {
    private const val TAG = "AIRI_TRACE"
    private val unsafe = Regex("[^A-Za-z0-9_.:-]")

    /** Bounds an identifier so free text cannot reach the log through an id field. */
    fun token(value: String?): String =
        value?.take(64)?.replace(unsafe, "_")?.ifEmpty { "-" } ?: "-"

    fun line(message: String, priority: Int = Log.INFO) {
        // Logging must never affect execution (android.util.Log also throws in plain JVM tests).
        runCatching { Log.println(priority, TAG, message) }
    }

    fun activity(event: ActivityEvent) {
        val priority = when (event.severity) {
            ActivitySeverity.ERROR -> Log.ERROR
            ActivitySeverity.WARN -> Log.WARN
            else -> Log.INFO
        }
        line(
            "activity cat=${event.category.name} phase=${event.metadata.phase.name} " +
                "status=${event.metadata.status?.name ?: "-"} tag=${token(event.machineTag)} " +
                "exec=${token(event.executionId)} action=${token(event.metadata.actionId)}",
            priority,
        )
    }

    /** Logs start, end, duration and failure type around [block], then rethrows. */
    inline fun <T> span(name: String, runId: String?, block: () -> T): T {
        val startedAt = System.currentTimeMillis()
        line("$name start run=${token(runId)}")
        var outcome = "ok"
        try {
            return block()
        } catch (e: CancellationException) {
            outcome = "cancelled"
            throw e
        } catch (e: Throwable) {
            outcome = "failed error=${e.javaClass.simpleName}"
            throw e
        } finally {
            line("$name $outcome run=${token(runId)} ms=${System.currentTimeMillis() - startedAt}")
        }
    }
}
