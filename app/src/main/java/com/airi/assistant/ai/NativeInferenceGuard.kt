package com.airi.assistant.ai

import java.io.File
import java.util.Properties

/**
 * Detects that the previous process died INSIDE native inference (audit 4.5).
 *
 * A SIGSEGV / native OOM in llama.cpp cannot be caught by `catch (Throwable)`; the whole app dies, and
 * because the saved model auto-loads on start, the next launch can crash the same way — a crash loop.
 * Running inference in a separate process (the full fix) needs an IPC service plus on-device testing;
 * this guard is the safe interim step:
 *
 *  1. [begin] writes a tiny marker file just before a native load/generate call, [end] deletes it.
 *  2. On the next start [onProcessStart] finds a leftover marker => the process died in that phase.
 *  3. If the death happened while LOADING a model, [shouldSkipAutoLoad] tells the startup path not to
 *     auto-load that same file again; an explicit user-initiated load clears the suppression.
 *
 * Plain files + java.util.Properties only, so it is JVM-unit-testable. All operations are best-effort
 * and never throw. Not initialised => every call is a no-op.
 */
object NativeInferenceGuard {
    data class CrashRecord(val phase: String, val subject: String, val consecutive: Int)

    @Volatile private var dir: File? = null
    @Volatile var lastCrash: CrashRecord? = null
        private set

    private const val MARKER = "native_inference.marker"
    private const val STATE = "native_inference.state"

    /** Call once at process start. Returns the crash record if the previous run died in native code. */
    @Synchronized
    fun onProcessStart(directory: File): CrashRecord? {
        dir = directory
        return runCatching {
            directory.mkdirs()
            val marker = File(directory, MARKER)
            if (!marker.isFile) { lastCrash = null; return@runCatching null }
            val m = readProps(marker)
            marker.delete()
            val state = readProps(File(directory, STATE))
            val prevSubject = state.getProperty("subject", "")
            val prevCount = state.getProperty("count", "0").toIntOrNull() ?: 0
            val phase = m.getProperty("phase", "unknown")
            val subject = m.getProperty("subject", "")
            val count = if (prevSubject == subject) prevCount + 1 else 1
            writeProps(File(directory, STATE), Properties().apply {
                setProperty("phase", phase); setProperty("subject", subject); setProperty("count", count.toString())
            })
            CrashRecord(phase, subject, count).also { lastCrash = it }
        }.getOrNull()
    }

    @Synchronized
    fun begin(phase: String, subject: String) {
        val d = dir ?: return
        runCatching {
            writeProps(File(d, MARKER), Properties().apply {
                setProperty("phase", phase); setProperty("subject", subject)
                setProperty("ts", System.currentTimeMillis().toString())
            })
        }
    }

    @Synchronized
    fun end() {
        val d = dir ?: return
        runCatching { File(d, MARKER).delete() }
    }

    /** A native call finished normally: any earlier crash suppression for [subject] is lifted. */
    @Synchronized
    fun recordSuccess(subject: String) {
        val d = dir ?: return
        runCatching {
            val f = File(d, STATE)
            if (f.isFile && readProps(f).getProperty("subject") == subject) f.delete()
        }
        if (lastCrash?.subject == subject) lastCrash = null
    }

    /** True when the last run crashed while loading [modelPath]; startup must not auto-load it again. */
    @Synchronized
    fun shouldSkipAutoLoad(modelPath: String): Boolean {
        val d = dir ?: return false
        return runCatching {
            val s = readProps(File(d, STATE))
            s.getProperty("phase") == "load" && s.getProperty("subject") == modelPath &&
                (s.getProperty("count", "0").toIntOrNull() ?: 0) >= 1
        }.getOrDefault(false)
    }

    /** The user explicitly asked to load [modelPath] (or removed it): forget the suppression. */
    @Synchronized
    fun clearSuppression(modelPath: String) = recordSuccess(modelPath)

    private fun readProps(f: File): Properties =
        Properties().also { p -> if (f.isFile) f.inputStream().use { p.load(it) } }

    private fun writeProps(f: File, p: Properties) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.outputStream().use { p.store(it, null) }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }
}
