package com.airi.assistant.ui.screens

import android.text.format.DateFormat
import com.airi.assistant.ai.agent.trace.AgentStep
import com.airi.assistant.ai.agent.trace.AgentTrace
import com.airi.assistant.ai.agent.trace.ModelTurnSteps
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Locale-aware date formatting for the agent-log screens. The skeleton is resolved per
 * locale, so Arabic/Spanish/Chinese get native month names and ordering instead of the
 * hard-coded English "MMM d, HH:mm" pattern.
 */
internal fun formatTraceDate(timestampMs: Long, withSeconds: Boolean = false): String {
    val locale = Locale.getDefault()
    val skeleton = if (withSeconds) "MMMdHHmmss" else "MMMdHHmm"
    // DateFormat is an Android framework API. The JVM test runner does not provide its
    // implementation, so retain the Android locale-aware pattern when available and use a
    // deterministic Java fallback for host-side tests and tooling.
    val pattern = runCatching { DateFormat.getBestDateTimePattern(locale, skeleton) }
        .getOrElse { if (withSeconds) "MMM d, HH:mm:ss" else "MMM d, HH:mm" }
    return SimpleDateFormat(pattern, locale).format(Date(timestampMs))
}

/** Plain-text export of a trace for the clipboard. Content is already redacted by the trace manager. */
internal fun AgentTrace.toClipboardText(): String = buildString {
    appendLine(originalInput)
    appendLine("${formatTraceDate(timestamp, withSeconds = true)} | $successCount/$stepCount")
    val meta = listOfNotNull(
        (resolvedModel ?: model)?.takeIf { it.isNotBlank() },
        (resolvedProvider ?: provider)?.takeIf { it.isNotBlank() },
        tokenTotals()?.let { "${formatTokenCount(it.prompt)} in / ${formatTokenCount(it.output)} out tokens" },
        runDurationMs().takeIf { it > 0L }?.let { "$it ms" },
    )
    if (meta.isNotEmpty()) appendLine(meta.joinToString(" | "))
    steps.forEachIndexed { index, step ->
        appendLine()
        val turn = ModelTurnSteps.view(step)
        if (turn != null) {
            // A model call is bookkeeping: keep it to what a reader needs, not the raw cost keys.
            val who = listOfNotNull(turn.provider, turn.model).joinToString(" / ")
            appendLine("${index + 1}. Model call ${turn.turn ?: ""}".trimEnd() + if (who.isNotEmpty()) " ($who)" else "")
            val tokens = "${turn.promptTokens ?: 0} in / ${turn.outputTokens ?: 0} out"
            val finish = turn.finishReason?.let { ", $it" }.orEmpty()
            appendLine("   $tokens$finish")
            return@forEachIndexed
        }
        appendLine("${index + 1}. ${step.displayName} (${step.typeLabel})")
        step.inputParams.forEach { (k, v) -> appendLine("   $k: $v") }
        val detail = step.error ?: step.outputSummary
        if (detail.isNotBlank()) appendLine("   $detail")
    }
    if (finalResult.isNotBlank()) {
        appendLine()
        appendLine(finalResult)
    }
}.trimEnd()


/**
 * Text shown in the step-detail dialog and copied from it. A model call gets a readable summary
 * (who served it, tokens, finish reason, cost provenance); every other step keeps the raw dump.
 */
internal fun AgentStep.toDetailText(): String {
    val turn = ModelTurnSteps.view(this)
    if (turn == null) return buildString {
        appendLine("$displayName ($typeLabel)")
        if (durationMs > 0L) appendLine("$durationMs ms")
        inputParams.forEach { (k, v) -> appendLine("$k: $v") }
        val body = error ?: outputSummary
        if (body.isNotBlank()) { appendLine(); append(body) }
    }.trimEnd()
    return buildString {
        val who = listOfNotNull(turn.provider, turn.model).joinToString(" / ")
        appendLine("Model call ${turn.turn ?: ""}".trimEnd() + if (who.isNotEmpty()) " ($who)" else "")
        if (turn.switched) {
            val asked = listOfNotNull(turn.requestedProvider, turn.requestedModel).joinToString(" / ")
            appendLine("requested: $asked")
            turn.fallbackReason?.let { appendLine("fallback: $it") }
        }
        appendLine("tokens: ${turn.promptTokens ?: 0} in / ${turn.outputTokens ?: 0} out (${turn.usageSource ?: "unavailable"})")
        turn.finishReason?.let { appendLine("finish: $it") }
        turn.toolChoice?.let { appendLine("tool choice: $it") }
        turn.durationMs?.let { appendLine("$it ms") }
        turn.cost?.let { c ->
            appendLine(if (c.amount != null) "cost: ${c.amount} ${c.currency.orEmpty()} (${c.state.name.lowercase()})" else "cost: unavailable (${c.reasonCode.orEmpty()})")
        }
    }.trimEnd()
}
