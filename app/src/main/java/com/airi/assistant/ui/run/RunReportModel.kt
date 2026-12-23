package com.airi.assistant.ui.run

import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.ai.agent.trace.ModelTurnSteps
import com.airi.assistant.ui.generative.CardItem
import com.airi.assistant.ui.generative.GenerativeUiBlock
import com.airi.assistant.ui.generative.GenerativeUiDocument
import com.airi.assistant.ui.generative.GenerativeUiLimits
import com.airi.assistant.ui.generative.TimelineItem
import com.airi.assistant.ui.screens.costTotals
import com.airi.assistant.ui.screens.formatTokenCount
import com.airi.assistant.ui.screens.tokenTotals
import java.util.Locale

/** Localized words of the run report; resolved by the screen so the model stays pure. */
data class RunReportLabels(
    val title: String,
    val summary: String,
    val duration: String,
    val steps: String,
    val failedSteps: String,
    val tokens: String,
    val cost: String,
    val costEstimated: String,
    val costPartial: String,
    val slowest: String,
    val secondsUnit: String,
    val byKind: String,
    val modelCalls: String,
    val columnTurn: String,
    val columnModel: String,
    val columnInput: String,
    val columnOutput: String,
    val path: String,
    val problems: String,
    val statusDone: String,
    val statusFailed: String,
    val statusRunning: String,
    val categoryName: (String) -> String,
    val stepTitle: (StepRow) -> String,
)

private const val TOP_SLOWEST = 6
private const val MAX_PROBLEMS = 5

private fun String.bounded(max: Int = GenerativeUiLimits.MAX_TEXT): String =
    if (length <= max) this else take(max - 1) + "…"

/**
 * Wall-clock span of the recorded events. Summing step durations would count parallel calls, and a
 * plan step together with its tools, more than once; the sum is only the fallback without events.
 */
private fun elapsedMs(trace: AgentTrace, rows: List<StepRow>, modelMs: Long): Long {
    val times = trace.timeline.map { it.timestampMs }.filter { it > 0L }
    val span = if (times.size >= 2) times.max() - times.min() else 0L
    return if (span > 0L) span else rows.sumOf { it.durationMs ?: 0L } + modelMs
}

internal fun reportDuration(ms: Long, secondsUnit: String): String =
    String.format(Locale.US, "%.1f", ms.coerceAtLeast(0L) / 1000.0) + " " + secondsUnit

/**
 * The run as a native generative-UI surface, built deterministically from the recorded trace: no
 * model call, no tokens, no invented numbers, and no actions (nothing here can run a tool). It uses
 * the same closed component catalog and limits as model-authored surfaces. Null when the run has no
 * work worth summarizing.
 */
fun buildRunReport(trace: AgentTrace, rows: List<StepRow>, labels: RunReportLabels): GenerativeUiDocument? {
    val turns = trace.steps.mapNotNull { ModelTurnSteps.view(it) }
    if (rows.isEmpty() && turns.isEmpty()) return null
    val blocks = mutableListOf<GenerativeUiBlock>()

    val failed = rows.count { it.status == StepStatus.FAILED }
    val totalMs = elapsedMs(trace, rows, turns.sumOf { it.durationMs ?: 0L })
    val kpis = buildList {
        if (totalMs > 0L) add(CardItem("kpi_time", labels.duration, reportDuration(totalMs, labels.secondsUnit), null))
        add(CardItem("kpi_steps", labels.steps, rows.size.toString(), null))
        if (failed > 0) add(CardItem("kpi_failed", labels.failedSteps, failed.toString(), null))
        trace.tokenTotals()?.let {
            add(CardItem("kpi_tokens", labels.tokens, "↓ ${formatTokenCount(it.prompt)}  ↑ ${formatTokenCount(it.output)}", null))
        }
        trace.costTotals()?.takeIf { it.hasAmount }?.let { cost ->
            val amount = cost.amounts.entries.joinToString(" + ") { "${it.value} ${it.key}" }
            val notes = listOfNotNull(
                labels.costEstimated.takeIf { cost.estimated },
                labels.costPartial.takeIf { cost.partial },
            )
            val body = if (notes.isEmpty()) amount else "$amount (${notes.joinToString(" · ")})"
            add(CardItem("kpi_cost", labels.cost, body.bounded(), null))
        }
    }
    blocks += GenerativeUiBlock.Cards("report_summary", labels.summary, kpis)

    val problems = rows.filter { it.status == StepStatus.FAILED }.take(MAX_PROBLEMS)
    if (problems.isNotEmpty()) {
        blocks += GenerativeUiBlock.Cards(
            "report_problems",
            labels.problems,
            problems.mapIndexed { i, row ->
                CardItem(
                    "problem_$i",
                    labels.stepTitle(row).bounded(),
                    (row.errorMessage ?: labels.statusFailed).bounded(),
                    null,
                )
            },
        )
    }

    val slowest = rows.withIndex()
        // A plan step contains its tool calls, so ranking both would count the same time twice.
        .filter { (it.value.durationMs ?: 0L) > 0L && planStepNumber(it.value.name) == null }
        .sortedByDescending { it.value.durationMs }
        .take(TOP_SLOWEST)
    if (slowest.size >= 2) {
        blocks += GenerativeUiBlock.BarChart(
            id = "report_slowest",
            title = labels.slowest,
            // The step number keeps equal tool names distinguishable.
            labels = slowest.map { "${it.index + 1}. ${it.value.subject ?: it.value.name.replace('_', ' ')}".bounded(28) },
            values = slowest.map { (it.value.durationMs ?: 0L) / 1000f },
            unit = " " + labels.secondsUnit,
        )
    }

    val kinds = rows.groupingBy { it.category }.eachCount().entries.sortedByDescending { it.value }
    if (kinds.size >= 2) {
        blocks += GenerativeUiBlock.PieChart(
            "report_kinds",
            labels.byKind,
            kinds.map { labels.categoryName(it.key) },
            kinds.map { it.value.toFloat() },
        )
    }

    if (turns.isNotEmpty()) {
        blocks += GenerativeUiBlock.Table(
            "report_models",
            labels.modelCalls,
            listOf(labels.columnTurn, labels.columnModel, labels.columnInput, labels.columnOutput),
            turns.takeLast(GenerativeUiLimits.MAX_TABLE_ROWS).mapIndexed { i, turn ->
                listOf(
                    (turn.turn ?: (i + 1)).toString(),
                    // Vendor prefixes are dropped so the column stays narrow on a phone.
                    (turn.model ?: turn.provider ?: "—").substringAfterLast('/').bounded(22),
                    turn.promptTokens?.let(::formatTokenCount) ?: "—",
                    turn.outputTokens?.let(::formatTokenCount) ?: "—",
                )
            },
        )
    }

    if (rows.isNotEmpty()) {
        // The newest steps are kept: that is where the outcome and any failure are.
        val first = (rows.size - GenerativeUiLimits.MAX_ITEMS).coerceAtLeast(0)
        blocks += GenerativeUiBlock.Timeline(
            "report_path",
            labels.path,
            rows.drop(first).mapIndexed { i, row ->
                TimelineItem(
                    id = "path_$i",
                    label = labels.stepTitle(row).bounded(),
                    detail = row.durationMs?.let { reportDuration(it, labels.secondsUnit) },
                    status = when (row.status) {
                        StepStatus.DONE -> labels.statusDone
                        StepStatus.FAILED -> labels.statusFailed
                        StepStatus.RUNNING -> labels.statusRunning
                    },
                )
            },
        )
    }

    return GenerativeUiDocument(
        version = 1,
        title = labels.title,
        description = null,
        blocks = blocks.take(GenerativeUiLimits.MAX_BLOCKS),
    )
}
