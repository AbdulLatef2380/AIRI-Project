package com.airi.assistant.ui.activity

import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.execution.privacy.PrivacyGuard
import com.airi.assistant.security.CommandRedactor
import java.io.File
import java.net.URI
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class TaskHistoryState(
    val records: Map<String, TaskRunRecord> = emptyMap(),
    val targets: Map<String, String> = emptyMap(),
    /** Stars (1..5) the person gave a task, by session. */
    val ratings: Map<String, Int> = emptyMap(),
)

/**
 * Only named arguments of named tools are kept. Message text, note or file content and typed text are
 * never read, and URLs lose their user info, query and fragment.
 */
fun taskTarget(tool: String, params: Map<String, String>): String? {
    fun arg(vararg keys: String) = keys.firstNotNullOfOrNull { params[it]?.trim()?.takeIf(String::isNotEmpty) }
    val raw = when {
        tool == "web_search" || tool == "skill_web_search" -> arg("query")
        tool == "fetch_url" || tool == "open_url" || tool == "skill_website_reader" -> arg("url")?.let(::pageOnly)
        tool == "terminal_execute" -> arg("command")
        tool == "write_file" -> arg("filename", "file_name", "file_path", "filepath", "path", "name")
            ?.substringAfterLast('/')
        tool == "open_app" -> arg("app_name", "package")
        tool.startsWith("connector_") -> arg("action", "operation")
        else -> null
    } ?: return null
    return PrivacyGuard.redactForTrace(CommandRedactor.redact(raw), 160).takeIf { it.isNotBlank() }
}

private fun pageOnly(url: String): String? = runCatching {
    val uri = URI(url)
    uri.host?.let { it + uri.rawPath.orEmpty() }
}.getOrNull()

/**
 * On-device task history. It keeps a compact record of every run after the trace log evicts it, the
 * tool targets the trace deliberately withholds, and the person's ratings. It is not part of any trace
 * export, and it is purged by the same deletions as the trace log.
 */
object TaskHistory {
    private const val MAX_RECORDS = 500
    private const val MAX_TARGETS = 3_000

    private val lock = Any()
    private val _state = MutableStateFlow(TaskHistoryState())
    val state: StateFlow<TaskHistoryState> = _state.asStateFlow()
    @Volatile private var file: File? = null
    private val writer by lazy {
        Executors.newSingleThreadExecutor { Thread(it, "task-history").apply { isDaemon = true } }
    }

    /**
     * Called once at startup, before the trace log loads. The file is read on the writer thread, ahead
     * of any queued write; a damaged file starts an empty history.
     */
    fun attach(target: File) {
        file = target
        writer.execute {
            val saved = runCatching { decode(target.readText()) }.getOrNull() ?: return@execute
            synchronized(lock) {
                val now = _state.value
                _state.value = TaskHistoryState(
                    records = saved.records + now.records,
                    targets = saved.targets + now.targets,
                    ratings = saved.ratings + now.ratings,
                )
            }
        }
    }

    fun record(traces: List<AgentTrace>) {
        val finished = traces.filter { !it.inProgress && it.sessionId.isNotBlank() }
        if (finished.isEmpty()) return
        update { current ->
            val merged = current.records + finished.map(::taskRunRecord).associateBy { it.key }
            current.copy(
                records = merged.values.sortedBy { it.run.startedAtMs }.takeLast(MAX_RECORDS).associateBy { it.key },
            )
        }
    }

    fun noteTarget(executionId: String, actionId: String, tool: String, params: Map<String, String>) {
        // Without a file there is nowhere to honour deletion from, so nothing is kept (unit tests too).
        if (file == null || executionId.isBlank() || actionId.isBlank()) return
        val target = runCatching { taskTarget(tool, params) }.getOrNull() ?: return
        val key = targetKey(executionId, actionId)
        update { current ->
            if (current.targets[key] == target) return@update current
            val targets = LinkedHashMap(current.targets)
            targets[key] = target
            while (targets.size > MAX_TARGETS) targets.remove(targets.keys.first())
            current.copy(targets = targets)
        }
    }

    fun rate(sessionId: String, stars: Int) {
        if (sessionId.isBlank() || stars !in 1..5) return
        update { it.copy(ratings = it.ratings + (sessionId to stars)) }
    }

    /**
     * Drops matching records with their targets; a session left without records loses its rating.
     * [executionIds] covers runs that are deleted before they ever produced a record.
     */
    fun purge(
        executionIds: Set<String>,
        matches: (sessionId: String, messageId: Long?, runId: String) -> Boolean,
    ): Set<String> {
        var removed = executionIds
        update { current ->
            val (gone, kept) = current.records.values.partition { matches(it.sessionId, it.messageId, it.run.id) }
            val executions = executionIds + gone.map { it.executionId }.filter { it.isNotBlank() }
            removed = executions
            val liveSessions = kept.map { it.sessionId }.toSet()
            val goneSessions = gone.map { it.sessionId }.toSet() - liveSessions
            TaskHistoryState(
                records = kept.associateBy { it.key },
                targets = current.targets.filterKeys { it.substringBefore('|') !in executions },
                ratings = current.ratings - goneSessions,
            )
        }
        return removed
    }

    fun clear() = update { TaskHistoryState() }

    private fun update(change: (TaskHistoryState) -> TaskHistoryState) {
        synchronized(lock) {
            val next = change(_state.value)
            if (next == _state.value) return
            _state.value = next
        }
        val target = file ?: return
        // Encode when the write runs, so a queued write can never restore deleted data.
        writer.execute {
            runCatching {
                val temp = File(target.parentFile, target.name + ".tmp")
                temp.writeText(encode(_state.value))
                if (!temp.renameTo(target)) {
                    target.writeText(temp.readText())
                    temp.delete()
                }
            }
        }
    }

    internal fun encode(state: TaskHistoryState): String = JSONObject().apply {
        put("records", JSONArray().also { array -> state.records.values.forEach { array.put(it.toJson()) } })
        put("targets", state.targets.toJson())
        put("ratings", JSONObject().also { json -> state.ratings.forEach { (k, v) -> json.put(k, v) } })
    }.toString()

    internal fun decode(text: String): TaskHistoryState {
        val json = JSONObject(text)
        val array = json.optJSONArray("records") ?: JSONArray()
        val records = (0 until array.length()).mapNotNull { index ->
            runCatching { recordFrom(array.getJSONObject(index)) }.getOrNull()
        }
        val ratings = json.optJSONObject("ratings") ?: JSONObject()
        return TaskHistoryState(
            records = records.associateBy { it.key },
            targets = json.optJSONObject("targets").stringMap(),
            ratings = ratings.keys().asSequence().associateWith { ratings.optInt(it) },
        )
    }

    private fun Map<String, String>.toJson() =
        JSONObject().also { json -> forEach { (k, v) -> json.put(k, v) } }

    private fun JSONObject?.stringMap(): Map<String, String> =
        this?.let { json -> json.keys().asSequence().associateWith { json.optString(it) } }.orEmpty()

    private fun TaskRunRecord.toJson() = JSONObject().also { json ->
        json.put("id", run.id).put("title", run.title).put("state", run.state.name)
        json.put("start", run.startedAtMs)
        run.finishedAtMs?.let { json.put("end", it) }
        json.put("session", sessionId).put("execution", executionId)
        messageId?.let { json.put("message", it) }
        json.put("in", inputTokens).put("out", outputTokens).put("estimated", tokensEstimated)
        json.put("billed", billedByCurrency.toJson()).put("approx", estimatedByCurrency.toJson())
        json.put("unpriced", unpricedTurns).put("truncated", truncated)
        json.put("actions", JSONArray().also { array ->
            actions.forEach { action ->
                val item = JSONObject().put("id", action.actionId).put("tool", action.tool)
                item.put("outcome", action.outcome.name).put("start", action.startedAtMs)
                action.durationMs?.let { item.put("duration", it) }
                action.errorCode?.let { item.put("error", it) }
                array.put(item)
            }
        })
    }

    private fun recordFrom(json: JSONObject): TaskRunRecord {
        val id = json.getString("id")
        val execution = json.optString("execution")
        val actions = json.optJSONArray("actions") ?: JSONArray()
        return TaskRunRecord(
            run = TaskRun(
                id = id,
                title = json.optString("title"),
                state = TaskRunState.valueOf(json.getString("state")),
                startedAtMs = json.getLong("start"),
                finishedAtMs = if (json.has("end")) json.getLong("end") else null,
            ),
            sessionId = json.getString("session"),
            executionId = execution,
            messageId = if (json.has("message")) json.getLong("message") else null,
            actions = (0 until actions.length()).map { index ->
                val item = actions.getJSONObject(index)
                val tool = item.getString("tool")
                TaskAction(
                    runId = id,
                    actionId = item.getString("id"),
                    tool = tool,
                    kind = taskActionKind(tool),
                    outcome = TaskActionOutcome.valueOf(item.getString("outcome")),
                    startedAtMs = item.getLong("start"),
                    durationMs = if (item.has("duration")) item.getLong("duration") else null,
                    errorCode = if (item.has("error")) item.getString("error") else null,
                    executionId = execution,
                )
            },
            inputTokens = json.optLong("in"),
            outputTokens = json.optLong("out"),
            tokensEstimated = json.optBoolean("estimated"),
            billedByCurrency = json.optJSONObject("billed").stringMap(),
            estimatedByCurrency = json.optJSONObject("approx").stringMap(),
            unpricedTurns = json.optInt("unpriced"),
            truncated = json.optBoolean("truncated"),
        )
    }
}
