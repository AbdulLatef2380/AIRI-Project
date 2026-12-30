package com.airi.assistant.ui.computer

import com.airi.assistant.agent.loop.tool.AgentFileHistory
import com.airi.assistant.core.LiveStepDetail
import com.airi.assistant.ui.activity.ActivityStep
import com.airi.assistant.ui.activity.StepKind
import com.airi.assistant.ui.activity.StepState
import com.airi.assistant.ui.run.code.DiffKind
import com.airi.assistant.ui.run.code.LineDiff
import com.airi.assistant.ui.run.code.buildFileHistory

/**
 * Pure reading of one execution for the AIRI Computer: what each step looks like on screen and what
 * the run actually produced. Nothing is inferred that was not recorded: a step that did not finish
 * successfully is never counted as an achievement.
 */
enum class ComputerSurface { WEB, TERMINAL, EDITOR, TOOL }

enum class ComputerTab { SCREEN, STEPS, ACHIEVEMENTS, TASKS }

/** What one run did to one file. */
data class FileWork(
    val name: String,
    val created: Boolean,
    val original: String,
    val current: String,
    val added: Int,
    val removed: Int,
    val writes: Int,
    /** The step that wrote it last, when it can be told. */
    val stepId: String?,
)

data class CommandWork(val stepId: String, val command: String, val state: StepState, val durationMs: Long?)

data class SourceWork(val stepId: String, val query: String?, val links: List<String>)

data class Achievements(
    val files: List<FileWork>,
    val commands: List<CommandWork>,
    val sources: List<SourceWork>,
    val problems: List<ActivityStep>,
    val doneSteps: Int,
    val totalSteps: Int,
) {
    val createdCount: Int get() = files.count { it.created }
    val editedCount: Int get() = files.count { !it.created }
    val addedLines: Int get() = files.sumOf { it.added }
    val removedLines: Int get() = files.sumOf { it.removed }
    val linkCount: Int get() = sources.flatMap { it.links }.distinct().size
}

fun surfaceFor(kind: StepKind, detail: LiveStepDetail?): ComputerSurface {
    val inputs = detail?.inputs.orEmpty()
    return when {
        detail?.after != null || kind == StepKind.FILE_WRITE || kind == StepKind.FILE_READ -> ComputerSurface.EDITOR
        kind == StepKind.COMMAND || "command" in inputs -> ComputerSurface.TERMINAL
        kind == StepKind.SEARCH || "url" in inputs || "query" in inputs -> ComputerSurface.WEB
        else -> ComputerSurface.TOOL
    }
}

private val LINK = Regex("""https?://[^\s<>"'`|\[\]{}]+""", RegexOption.IGNORE_CASE)
private const val MAX_LINKS = 20

/** Web addresses in a tool's text, in order, without the punctuation that surrounded them. */
fun extractLinks(text: String): List<String> = LINK.findAll(text)
    .map { match ->
        var url = match.value.trimEnd('.', ',', ';', ':', '!', '?', '،', '؛', '؟')
        // A closing bracket belongs to the address only when the address opened it.
        while (url.endsWith(')') && url.count { it == '(' } < url.count { it == ')' }) url = url.dropLast(1)
        url
    }
    .filter { it.substringAfter("://").isNotBlank() }
    .distinct()
    .take(MAX_LINKS)
    .toList()

fun buildAchievements(
    steps: List<ActivityStep>,
    detail: (actionId: String?) -> LiveStepDetail?,
    snapshots: List<AgentFileHistory.Snapshot>,
): Achievements {
    val details = steps.associate { it.id to detail(it.actionId) }
    val done = steps.filter { it.state == StepState.DONE }

    val writeSteps = done.filter { details[it.id]?.after != null }
    val fromSnapshots = snapshots.map { it.fileName }.distinct().mapNotNull { name ->
        val history = buildFileHistory(name, snapshots) ?: return@mapNotNull null
        fileWork(
            name, history.createdInRun, history.original.orEmpty(), history.current, history.writes,
            writeSteps.lastOrNull { fileNameOf(details[it.id]) == name }?.id,
        )
    }
    // Snapshots are the full record. The bounded step detail covers only files they do not have.
    val recorded = fromSnapshots.mapTo(HashSet()) { it.name }
    val fromSteps = writeSteps.groupBy { fileNameOf(details[it.id]) }.mapNotNull { (name, writes) ->
        if (name == null || name in recorded) return@mapNotNull null
        val before = details[writes.first().id]?.before.orEmpty()
        val after = details[writes.last().id]?.after.orEmpty()
        fileWork(name, before.isEmpty(), before, after, writes.size, writes.last().id)
    }

    val commands = steps.filter { surfaceFor(it.kind, details[it.id]) == ComputerSurface.TERMINAL }.mapNotNull { step ->
        val command = details[step.id]?.inputs?.get("command")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        CommandWork(step.id, command, step.state, step.durationMs)
    }
    val sources = done.filter { surfaceFor(it.kind, details[it.id]) == ComputerSurface.WEB }.mapNotNull { step ->
        val info = details[step.id] ?: return@mapNotNull null
        val links = (listOfNotNull(info.inputs["url"]) + extractLinks(info.output)).distinct()
        val query = info.inputs["query"]?.takeIf(String::isNotBlank)
        if (query == null && links.isEmpty()) null else SourceWork(step.id, query, links)
    }
    return Achievements(
        files = fromSnapshots + fromSteps,
        commands = commands,
        sources = sources,
        problems = steps.filter { it.state == StepState.FAILED || it.state == StepState.INTERRUPTED },
        doneSteps = done.size,
        totalSteps = steps.size,
    )
}

private val FILE_KEYS = listOf("filename", "file_name", "file_path", "filepath", "path", "name")

fun fileNameOf(detail: LiveStepDetail?): String? = detail?.let { d ->
    FILE_KEYS.firstNotNullOfOrNull { key -> d.inputs[key]?.takeIf(String::isNotBlank) }?.trim()
}

private fun fileWork(
    name: String,
    created: Boolean,
    original: String,
    current: String,
    writes: Int,
    stepId: String?,
): FileWork {
    val lines = LineDiff.compute(original, current)
    return FileWork(
        name, created, original, current,
        added = lines.count { it.kind == DiffKind.ADDED },
        removed = lines.count { it.kind == DiffKind.REMOVED },
        writes = writes, stepId = stepId,
    )
}

/** The step on screen: the one the reader pinned, else whatever is happening now, else the last. */
fun shownStep(steps: List<ActivityStep>, pinned: String?): ActivityStep? =
    steps.firstOrNull { it.id == pinned }
        ?: steps.lastOrNull { it.state == StepState.RUNNING || it.state == StepState.WAITING }
        ?: steps.lastOrNull()
