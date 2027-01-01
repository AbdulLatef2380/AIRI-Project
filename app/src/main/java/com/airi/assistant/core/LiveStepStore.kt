package com.airi.assistant.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What one tool action received and returned, for on-screen viewing only. */
data class LiveStepDetail(
    val inputs: Map<String, String> = emptyMap(),
    val output: String = "",
    /** What the model wrote just before asking for this step. */
    val narration: String? = null,
    /** A written file before and after; [before] is empty for a new file. */
    val before: String? = null,
    val after: String? = null,
    /** What the model says this step is for. Shown as its title; the tool and inputs stay visible. */
    val label: String? = null,
)

/** Where [LiveStepStore] keeps its entries between process starts. All calls may throw. */
interface LiveStepPersistence {
    fun load(): Map<String, LiveStepDetail>
    fun save(entries: Map<String, LiveStepDetail>)
    fun delete()
}

/**
 * Backs the activity rows and the "AIRI Computer" sheet. The durable trace deliberately drops
 * inputs and outputs; this keeps them on the device only (never sent), bounded, and encrypted when
 * a [LiveStepPersistence] is attached. Callers must redact secrets before putting anything in.
 */
object LiveStepStore {
    const val MAX_STEPS = 1_000
    /** Bounds the encrypted file, which is rewritten whole: many short steps fit, few huge ones. */
    const val MAX_TOTAL_CHARS = 3_000_000
    const val MAX_CHARS = 4_000
    /** Outputs are what people open a step to read, so they get more room. */
    const val MAX_OUTPUT_CHARS = 20_000

    private val entries = LinkedHashMap<String, LiveStepDetail>()
    private val _revision = MutableStateFlow(0L)

    /** Changes whenever a detail is added, so screens can recompose. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val pendingNarration = HashMap<String, String>()

    /** Serialises disk access. Always taken before the object monitor, never after it. */
    private val ioLock = Any()
    @Volatile private var persistence: LiveStepPersistence? = null
    private var saveScheduled = false
    private val io by lazy {
        Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "airi-live-steps").apply { isDaemon = true }
        }
    }

    /** Restores saved entries off the caller's thread; anything recorded meanwhile wins. */
    fun attach(store: LiveStepPersistence, loader: Executor = io) {
        persistence = store
        loader.execute {
            synchronized(ioLock) {
                // An unreadable file (lost key, damaged bytes) just means no saved details.
                val saved = runCatching { store.load() }.getOrDefault(emptyMap())
                synchronized(this) {
                    val current = LinkedHashMap(entries)
                    entries.clear()
                    entries.putAll(saved)
                    current.forEach { (key, value) ->
                        entries.remove(key)
                        entries[key] = value
                    }
                    trim()
                    _revision.value += 1
                }
            }
        }
    }

    /** Writes the current entries now. */
    fun flush() {
        val store = persistence ?: return
        synchronized(ioLock) {
            val snapshot = synchronized(this) {
                saveScheduled = false
                LinkedHashMap(entries)
            }
            // A failed write keeps the in-memory copy; the next change tries again.
            if (snapshot.isNotEmpty()) runCatching { store.save(snapshot) }
        }
    }

    private fun scheduleSave() {
        if (persistence == null || saveScheduled) return
        saveScheduled = true
        io.schedule(Runnable { flush() }, 2, TimeUnit.SECONDS)
    }

    private fun trim() {
        var total = entries.values.sumOf { it.size() }
        while (entries.size > 1 && (entries.size > MAX_STEPS || total > MAX_TOTAL_CHARS)) {
            total -= entries.remove(entries.keys.first())?.size() ?: 0
        }
    }

    private fun LiveStepDetail.size(): Int =
        inputs.entries.sumOf { it.key.length + it.value.length } + output.length +
            (narration?.length ?: 0) + (label?.length ?: 0) + (before?.length ?: 0) + (after?.length ?: 0)

    /** Held until the next step of this execution starts. A blank text drops an unclaimed one. */
    @Synchronized
    fun setNarration(executionId: String, text: String) {
        if (text.isBlank()) pendingNarration.remove(executionId)
        else pendingNarration[executionId] = text.take(MAX_CHARS)
        while (pendingNarration.size > MAX_STEPS) pendingNarration.remove(pendingNarration.keys.first())
    }

    fun putLabel(executionId: String, actionId: String, label: String?) {
        if (label.isNullOrBlank()) return
        update(executionId, actionId) { it.copy(label = label.take(MAX_CHARS)) }
    }

    fun putChange(executionId: String, actionId: String, before: String, after: String) {
        update(executionId, actionId) { it.copy(before = before.take(MAX_CHARS), after = after.take(MAX_CHARS)) }
    }

    @Synchronized
    fun putInputs(executionId: String, actionId: String, inputs: Map<String, String>) {
        pendingNarration.remove(executionId)?.let { text ->
            update(executionId, actionId) { it.copy(narration = text) }
        }
        if (inputs.isEmpty()) return
        update(executionId, actionId) { it.copy(inputs = inputs.mapValues { e -> e.value.take(MAX_CHARS) }) }
    }

    /** Marks a step as a sub-agent's, so the computer can draw it on that agent's branch. */
    fun putAgent(executionId: String, actionId: String, agent: String) {
        update(executionId, actionId) { it.copy(inputs = it.inputs + (AGENT_KEY to agent.take(80))) }
    }

    const val AGENT_KEY = "airi_agent"

    fun putOutput(executionId: String, actionId: String, output: String) {
        if (output.isBlank()) return
        update(executionId, actionId) { it.copy(output = output.take(MAX_OUTPUT_CHARS)) }
    }

    @Synchronized
    fun get(executionId: String, actionId: String?): LiveStepDetail? =
        actionId?.let { entries["$executionId|$it"] }

    /** Every saved step of one run, as (action id, detail). */
    @Synchronized
    fun steps(executionId: String): List<Pair<String, LiveStepDetail>> = entries
        .filterKeys { it.substringBefore('|') == executionId }
        .map { (key, detail) -> key.substringAfter('|') to detail }

    /** Drops the details of deleted runs, in memory and in the saved copy. */
    fun remove(executionIds: Set<String>) {
        if (executionIds.isEmpty()) return
        synchronized(ioLock) {
            val left = synchronized(this) {
                executionIds.forEach(pendingNarration::remove)
                if (!entries.keys.removeAll { it.substringBefore('|') in executionIds }) return
                _revision.value += 1
                LinkedHashMap(entries)
            }
            val store = persistence ?: return
            // Never leave deleted content behind: if the rewrite fails, drop the file.
            if (left.isEmpty() || runCatching { store.save(left) }.isFailure) runCatching { store.delete() }
        }
    }

    /** Removes the details from memory and disk. Throws if the saved copy survives. */
    fun clear() {
        synchronized(ioLock) {
            synchronized(this) {
                entries.clear()
                pendingNarration.clear()
                _revision.value += 1
            }
            persistence?.delete()
        }
    }

    @Synchronized
    private fun update(executionId: String, actionId: String, change: (LiveStepDetail) -> LiveStepDetail) {
        val key = "$executionId|$actionId"
        entries[key] = change(entries[key] ?: LiveStepDetail())
        trim()
        _revision.value += 1
        scheduleSave()
    }
}

private val SUBJECT_KEYS = listOf("query", "command", "url", "file_name", "filename", "path", "title", "name")

/** The one argument that says what a step is about, as a single short line. */
fun LiveStepDetail.subject(): String? = SUBJECT_KEYS
    .firstNotNullOfOrNull { key -> inputs[key]?.takeIf(String::isNotBlank) }
    ?.trim()?.lineSequence()?.first()?.trim()?.take(80)

/** The readable part of a reply that goes on to call a tool: everything before the call itself. */
fun narrationBeforeToolCall(reply: String): String = reply
    .substringBefore("```")
    .substringBefore("{\"tool")
    .substringBefore("<tool")
    .trimEnd()
    .removeSuffix("{")
    .trim()
