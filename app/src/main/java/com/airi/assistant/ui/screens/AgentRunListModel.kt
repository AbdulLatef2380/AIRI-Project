package com.airi.assistant.ui.screens

import com.airi.assistant.ai.agent.trace.AgentStep
import com.airi.assistant.ai.agent.trace.AgentStepType
import com.airi.assistant.ai.agent.trace.ModelTurnSteps
import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.ai.agent.trace.CostState
import java.math.BigDecimal
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Pure presentation model for the agent-run list (Part 5, section 2).
 * Everything here is derived from the single trace store; no UI strings live here so the
 * mapping stays unit-testable and the screen resolves every label from strings.xml.
 */
internal enum class RunStatus { RUNNING, WAITING, COMPLETED, INTERRUPTED, FAILED }

internal enum class RunFilter {
    ALL, RUNNING, FAILED, HAS_FILES,
    PLANNING, MODEL, TOOLS, APPROVALS, GENUI, ARTIFACTS, ERRORS, RECOVERY,
    EXTERNAL_OPERATIONS, SUBAGENTS,
}

internal data class RunCounters(val files: Int, val commands: Int, val tools: Int) {
    val total: Int get() = files + commands + tools
}

/** One bounded, privacy-safe summary shared by the list row and detail header. */
internal data class RunInsights(
    val mode: String,
    val latestEvent: String?,
    val startedAt: Long,
    val finishedAt: Long?,
    val pendingApprovals: Int,
    val pendingExternalOperations: Int,
    val subagentCount: Int,
    val hasArtifacts: Boolean,
    val hasGenUi: Boolean,
    val executionSource: String,
    val fallbackOccurred: Boolean,
    val providerUnavailable: Boolean,
    val waitingForNetwork: Boolean,
    val requiresReconciliation: Boolean,
    val diagnosticSummary: String?,
) {
    val hasPendingWork: Boolean get() = pendingApprovals > 0 || pendingExternalOperations > 0
}

internal enum class RunDayBucket { TODAY, YESTERDAY, OTHER }

internal data class RunDayGroup(
    val dayStartMs: Long,
    val bucket: RunDayBucket,
    val runs: List<AgentTrace>,
)

internal fun AgentTrace.runStatus(): RunStatus = when {
    inProgress -> RunStatus.RUNNING
    timeline.lastOrNull()?.status == com.airi.assistant.core.ExecutionTraceStatus.WAITING -> RunStatus.WAITING
    timeline.any { it.kind == com.airi.assistant.core.ExecutionTraceKind.CANCELLED ||
        it.kind == com.airi.assistant.core.ExecutionTraceKind.TIMED_OUT ||
        it.kind == com.airi.assistant.core.ExecutionTraceKind.APPROVAL_CANCELLED ||
        it.kind == com.airi.assistant.core.ExecutionTraceKind.APPROVAL_TIMEOUT } -> RunStatus.INTERRUPTED
    success -> RunStatus.COMPLETED
    else -> RunStatus.FAILED
}

internal fun AgentTrace.runInsights(): RunInsights {
    val events = timeline.sortedWith(compareBy<com.airi.assistant.core.ExecutionTraceEvent> { it.sequence }.thenBy { it.timestampMs })
    val latest = events.lastOrNull()
    val approvalKinds = setOf(
        com.airi.assistant.core.ExecutionTraceKind.WAITING_FOR_APPROVAL,
        com.airi.assistant.core.ExecutionTraceKind.APPROVAL_REQUESTED,
        com.airi.assistant.core.ExecutionTraceKind.APPROVAL_WAITING,
    )
    val pendingApprovals = events.count { it.kind in approvalKinds && it.status == com.airi.assistant.core.ExecutionTraceStatus.WAITING }
    val pendingExternal = events.count { it.status == com.airi.assistant.core.ExecutionTraceStatus.WAITING && it.kind !in approvalKinds }
    val subagents = events.mapNotNull { event ->
        event.provenance?.takeIf { it.startsWith("subagent:") }?.removePrefix("subagent:")
            ?: event.machineTag?.takeIf { it.startsWith("subagent:") }?.removePrefix("subagent:")
    }.distinct().size
    fun containsAny(step: AgentStep, markers: List<String>): Boolean {
        val text = "${step.name} ${step.outputSummary}".lowercase()
        return markers.any(text::contains)
    }
    val artifact = steps.any { containsAny(it, listOf("artifact", "attachment", "file_created", "file_written", "document")) }
    val genUi = steps.any { containsAny(it, listOf("genui", "generative_ui", "airi-ui", "interactive ui")) }
    val reconciliation = events.any { it.kind == com.airi.assistant.core.ExecutionTraceKind.TOOL_UNKNOWN } || steps.any { it.orphanedParent }
    val finishedAt = events.lastOrNull { it.status == com.airi.assistant.core.ExecutionTraceStatus.COMPLETED ||
        it.status == com.airi.assistant.core.ExecutionTraceStatus.FAILED || it.status == com.airi.assistant.core.ExecutionTraceStatus.CANCELLED }?.timestampMs
    val fallback = !fallbackReason.isNullOrBlank() ||
        (requestedProvider != null && resolvedProvider != null && requestedProvider != resolvedProvider) ||
        (requestedModel != null && resolvedModel != null && requestedModel != resolvedModel)
    val providerUnavailable = events.any { "${it.summary} ${it.errorCode}".lowercase().let { text -> listOf("provider unavailable", "no provider", "provider_unavailable").any(text::contains) } }
    val waitingNetwork = events.any { it.status == com.airi.assistant.core.ExecutionTraceStatus.WAITING && "${it.summary} ${it.provenance}".lowercase().let { text -> listOf("network", "offline", "connection", "شبكة").any(text::contains) } }
    val localEvidence = events.any { "${it.provenance} ${it.summary}".contains("local", ignoreCase = true) }
    val cloudEvidence = events.any { "${it.provenance} ${it.summary}".contains("cloud", ignoreCase = true) || it.provenance?.contains("provider:", ignoreCase = true) == true }
    val executionSource = when {
        fallback -> "fallback"
        waitingNetwork -> "waiting_network"
        providerUnavailable -> "provider_unavailable"
        localEvidence && cloudEvidence -> "hybrid"
        cloudEvidence || resolvedProvider != null -> "cloud"
        localEvidence || resolvedModel != null -> "local"
        else -> "unknown"
    }
    return RunInsights(
        mode = when {
            events.any { it.provenance?.contains("cloud", ignoreCase = true) == true } -> "cloud"
            events.any { it.provenance?.contains("local", ignoreCase = true) == true } -> "local"
            else -> "unknown"
        },
        latestEvent = latest?.summary?.takeIf { it.isNotBlank() },
        startedAt = events.firstOrNull()?.timestampMs ?: timestamp,
        finishedAt = finishedAt,
        pendingApprovals = pendingApprovals,
        pendingExternalOperations = pendingExternal,
        subagentCount = subagents,
        hasArtifacts = artifact,
        hasGenUi = genUi,
        executionSource = executionSource,
        fallbackOccurred = fallback,
        providerUnavailable = providerUnavailable,
        waitingForNetwork = waitingNetwork,
        requiresReconciliation = reconciliation,
        diagnosticSummary = events.firstOrNull { !it.errorCode.isNullOrBlank() }?.errorCode,
    )
}

/** Total measured tool time. Zero when no step recorded a duration (legacy traces). */
internal fun AgentTrace.runDurationMs(): Long = steps.sumOf { it.durationMs.coerceAtLeast(0L) }

private val FILE_HINTS = listOf("file", "write", "read_", "edit", "document", "pdf", "docx", "xlsx", "csv")
private val COMMAND_HINTS = listOf("command", "shell", "terminal", "bash", "exec", "run_", "python", "compile")

/** Classifies tool steps into files / commands / other tools; non-tool steps are not counted. */
internal fun AgentTrace.runCounters(): RunCounters {
    var files = 0
    var commands = 0
    var tools = 0
    steps.forEach { step ->
        if (step.type != AgentStepType.TOOL && step.type != AgentStepType.SKILL) return@forEach
        val n = step.name.lowercase()
        when {
            FILE_HINTS.any(n::contains) -> files++
            COMMAND_HINTS.any(n::contains) -> commands++
            else -> tools++
        }
    }
    return RunCounters(files, commands, tools)
}

/** One-line preview of the final result (markdown markers and line breaks flattened). */
internal fun AgentTrace.resultPreview(maxChars: Int = 140): String =
    finalResult
        .replace(Regex("[`*_#>]+"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(maxChars)

internal fun AgentTrace.matchesQuery(query: String): Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return true
    return originalInput.contains(needle, ignoreCase = true) ||
        finalResult.contains(needle, ignoreCase = true) ||
        id.contains(needle, ignoreCase = true) ||
        traceId.contains(needle, ignoreCase = true) ||
        executionId.contains(needle, ignoreCase = true) ||
        messageId?.toString()?.contains(needle, ignoreCase = true) == true ||
        model.orEmpty().contains(needle, ignoreCase = true) ||
        provider.orEmpty().contains(needle, ignoreCase = true) ||
        resolvedModel.orEmpty().contains(needle, ignoreCase = true) ||
        resolvedProvider.orEmpty().contains(needle, ignoreCase = true) ||
        agentId.contains(needle, ignoreCase = true) ||
        steps.any { it.type != AgentStepType.MODEL_TURN &&
            (it.name.contains(needle, ignoreCase = true) ||
                it.error.orEmpty().contains(needle, ignoreCase = true) ||
                it.actionId.orEmpty().contains(needle, ignoreCase = true) ||
                it.parentId.orEmpty().contains(needle, ignoreCase = true)) } ||
        timeline.any { event ->
            listOf(event.taskId, event.runId, event.stepId, event.actionId, event.errorCode, event.machineTag)
                .filterNotNull().any { it.contains(needle, ignoreCase = true) }
        }
}

/** Number of runs the given filter would show; drives the counts on the filter chips. */
internal fun List<AgentTrace>.countFor(filter: RunFilter): Int = count { it.matchesFilter(filter) }

/** Provider-reported or estimated token totals across a run's model turns. */
internal data class TokenTotals(val prompt: Int, val output: Int) {
    val total: Int get() = prompt + output
}

/** Sums the model turns; null when the run has no turn or no turn carries a token count. */
internal fun AgentTrace.tokenTotals(): TokenTotals? {
    var prompt = 0
    var output = 0
    var seen = false
    steps.forEach { step ->
        val turn = ModelTurnSteps.view(step) ?: return@forEach
        val p = turn.promptTokens ?: 0
        val o = turn.outputTokens ?: 0
        if (p > 0 || o > 0) seen = true
        prompt += p.coerceAtLeast(0)
        output += o.coerceAtLeast(0)
    }
    return if (seen) TokenTotals(prompt, output) else null
}

/** Compact token count for small surfaces: 950, 1.2k, 48k, 1.5M. */
internal fun formatTokenCount(count: Int): String {
    val n = count.coerceAtLeast(0)
    return when {
        n < 1_000 -> n.toString()
        n < 100_000 -> compactNumber(n / 1_000.0, "k")
        n < 1_000_000 -> "${n / 1_000}k"
        else -> compactNumber(n / 1_000_000.0, "M")
    }
}

private fun compactNumber(value: Double, unit: String): String {
    val text = String.format(Locale.US, "%.1f", value)
    return (if (text.endsWith(".0")) text.dropLast(2) else text) + unit
}

/**
 * Money spent by a run, per currency. [estimated] is true when any amount comes from a rate-card
 * estimate rather than a provider bill; [unavailableTurns] counts model calls whose price could not
 * be determined, so the total is then only a lower bound and the UI must say so.
 */
internal data class CostTotals(
    val amounts: Map<String, String>,
    val estimated: Boolean,
    val unavailableTurns: Int,
) {
    val hasAmount: Boolean get() = amounts.isNotEmpty()
    val partial: Boolean get() = unavailableTurns > 0
}

/** Sums the stored per-call costs; null when the run recorded no model call at all. */
internal fun AgentTrace.costTotals(): CostTotals? {
    val sums = linkedMapOf<String, BigDecimal>()
    var estimated = false
    var unavailable = 0
    var turns = 0
    steps.forEach { step ->
        val turn = ModelTurnSteps.view(step) ?: return@forEach
        turns++
        val cost = turn.cost
        val amount = cost?.amount?.toBigDecimalOrNull()
        val currency = cost?.currency
        if (cost == null || cost.state == CostState.UNAVAILABLE || amount == null || currency.isNullOrBlank()) {
            unavailable++
            return@forEach
        }
        if (cost.state == CostState.ESTIMATED) estimated = true
        sums[currency] = (sums[currency] ?: BigDecimal.ZERO).add(amount)
    }
    if (turns == 0) return null
    return CostTotals(
        amounts = sums.mapValues { it.value.stripTrailingZeros().toPlainString() },
        estimated = estimated,
        unavailableTurns = unavailable,
    )
}

/** First real (non model-turn) step that failed, in recorded order; null when none did. */
internal fun AgentTrace.firstFailedStep(): AgentStep? = steps.firstOrNull {
    it.type != AgentStepType.MODEL_TURN &&
        (it.error != null || !it.success ||
            it.traceStatus == com.airi.assistant.core.ExecutionTraceStatus.FAILED)
}

internal fun AgentTrace.matchesFilter(filter: RunFilter): Boolean = when (filter) {
    RunFilter.ALL -> true
    RunFilter.RUNNING -> inProgress
    RunFilter.FAILED -> !inProgress && runStatus() == RunStatus.FAILED
    RunFilter.HAS_FILES -> runCounters().files > 0
    RunFilter.PLANNING -> timeline.any { it.kind in setOf(com.airi.assistant.core.ExecutionTraceKind.PLAN_CREATED, com.airi.assistant.core.ExecutionTraceKind.PLANNING, com.airi.assistant.core.ExecutionTraceKind.STEP_STARTED, com.airi.assistant.core.ExecutionTraceKind.STEP_COMPLETED) } || steps.any { it.type == AgentStepType.PLAN || it.type == AgentStepType.TASK_STEP }
    RunFilter.MODEL -> steps.any { it.type == AgentStepType.MODEL_TURN } || timeline.any { it.provenance?.contains("model", ignoreCase = true) == true || it.machineTag?.startsWith("runtime_model_") == true }
    RunFilter.TOOLS -> runCounters().tools > 0 || steps.any { it.type == AgentStepType.SKILL || it.type == AgentStepType.TOOL }
    RunFilter.APPROVALS -> timeline.any { it.kind.name.startsWith("APPROVAL_") || it.kind == com.airi.assistant.core.ExecutionTraceKind.WAITING_FOR_APPROVAL }
    RunFilter.GENUI -> runInsights().hasGenUi
    RunFilter.ARTIFACTS -> runInsights().hasArtifacts
    RunFilter.ERRORS -> hasErrors || timeline.any { it.status == com.airi.assistant.core.ExecutionTraceStatus.FAILED }
    RunFilter.RECOVERY -> timeline.any { it.kind == com.airi.assistant.core.ExecutionTraceKind.RECOVERING || it.kind == com.airi.assistant.core.ExecutionTraceKind.REFLECTING }
    RunFilter.EXTERNAL_OPERATIONS -> timeline.any { event -> "${event.summary} ${event.provenance} ${event.machineTag}".lowercase().let { text -> listOf("external", "connector", "network", "cloud", "browser", "upload", "download", "شبكة").any(text::contains) } }
    RunFilter.SUBAGENTS -> runInsights().subagentCount > 0
}

/** Title is the first non-blank line of the request. */
internal fun AgentTrace.runTitle(): String =
    originalInput.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() }.orEmpty()

internal fun dayStartMs(timestampMs: Long, zone: TimeZone = TimeZone.getDefault()): Long =
    Calendar.getInstance(zone).apply {
        timeInMillis = timestampMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

/**
 * Filters, sorts and groups runs by local calendar day. A running run is pinned to the top of
 * the first group regardless of its start time, per the spec ("pinned at the top of the list").
 */
internal fun buildRunList(
    traces: List<AgentTrace>,
    query: String,
    filter: RunFilter,
    nowMs: Long = System.currentTimeMillis(),
    zone: TimeZone = TimeZone.getDefault(),
): List<RunDayGroup> {
    val visible = traces
        .filter { it.matchesFilter(filter) && it.matchesQuery(query) }
        .sortedWith(compareByDescending<AgentTrace> { it.inProgress }.thenByDescending { it.timestamp })
    if (visible.isEmpty()) return emptyList()
    val today = dayStartMs(nowMs, zone)
    val yesterday = dayStartMs(today - 1L, zone)
    val pinned = visible.filter { it.inProgress }
    val rest = visible.filterNot { it.inProgress }
    val groups = mutableListOf<RunDayGroup>()
    if (pinned.isNotEmpty()) groups += RunDayGroup(today, RunDayBucket.TODAY, pinned)
    rest.groupBy { dayStartMs(it.timestamp, zone) }
        .toSortedMap(compareByDescending<Long> { it })
        .forEach { (day, runs) ->
            val bucket = when (day) {
                today -> RunDayBucket.TODAY
                yesterday -> RunDayBucket.YESTERDAY
                else -> RunDayBucket.OTHER
            }
            // Merge into the pinned "today" group so the day header appears once.
            val last = groups.lastOrNull()
            if (last != null && last.dayStartMs == day && last.bucket == bucket) {
                groups[groups.lastIndex] = last.copy(runs = last.runs + runs)
            } else {
                groups += RunDayGroup(day, bucket, runs)
            }
        }
    return groups
}
