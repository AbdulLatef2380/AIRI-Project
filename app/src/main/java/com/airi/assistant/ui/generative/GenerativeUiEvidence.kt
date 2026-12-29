package com.airi.assistant.ui.generative

import com.airi.assistant.core.LiveStepDetail
import java.math.BigDecimal

/**
 * Answers "where did this number come from?" from what the tools actually returned in this run,
 * not from anything the model says about itself. A hit means the same figure appears in that
 * output; it does not prove the output meant the same quantity.
 */
object GenerativeUiEvidence {
    /** [step] is the run's action id; [excerpt] the text around the first matching number. */
    data class Match(val step: String, val number: String, val excerpt: String, val subject: String?)

    private const val MIN_DIGITS = 2
    private const val MAX_NUMBERS = 40
    private const val EXCERPT_RADIUS = 60
    private val numberPattern = Regex("(?<![\\p{L}\\p{N}_.])\\p{Nd}+(?:[,\u066C]\\p{Nd}{3})*(?:[.\u066B]\\p{Nd}+)?(?![\\p{N}_])")

    /** The figures a block shows. Short ones ("3", "7") match by accident too often to count. */
    fun numbers(block: GenerativeUiBlock): List<String> {
        val texts: List<String> = when (block) {
            is GenerativeUiBlock.Stat -> listOfNotNull(block.value, block.delta, block.supportingText)
            is GenerativeUiBlock.Table -> block.rows.flatten()
            is GenerativeUiBlock.BarChart -> block.values.map(::plain)
            is GenerativeUiBlock.LineChart -> block.values.map(::plain)
            is GenerativeUiBlock.PieChart -> block.values.map(::plain)
            is GenerativeUiBlock.Columns -> block.items.flatMap { listOfNotNull(it.value) + it.points }
            is GenerativeUiBlock.Badges -> block.items.map { it.label }
            is GenerativeUiBlock.Cards -> block.items.map { it.body }
            is GenerativeUiBlock.Timeline -> block.items.mapNotNull { it.detail }
            else -> emptyList()
        }
        return texts.flatMap { text -> numberPattern.findAll(text).map { canonical(it.value) }.toList() }
            .filter { number -> number.count(Char::isDigit) >= MIN_DIGITS }
            .distinct()
            .take(MAX_NUMBERS)
    }

    /** [steps] are (action id, detail) in run order. Each number is reported from its first step. */
    fun find(numbers: List<String>, steps: List<Pair<String, LiveStepDetail>>): List<Match> {
        val waiting = numbers.toMutableSet()
        val matches = mutableListOf<Match>()
        for ((step, detail) in steps) {
            if (waiting.isEmpty()) break
            // The UI tool echoes the model's own figures back, which would prove nothing.
            if ("document" in detail.inputs || detail.output.contains("```airi-ui")) continue
            for (hit in numberPattern.findAll(detail.output)) {
                val number = canonical(hit.value)
                if (!waiting.remove(number)) continue
                val from = (hit.range.first - EXCERPT_RADIUS).coerceAtLeast(0)
                val to = (hit.range.last + 1 + EXCERPT_RADIUS).coerceAtMost(detail.output.length)
                val excerpt = detail.output.substring(from, to).replace(Regex("\\s+"), " ").trim()
                matches += Match(step, number, excerpt, detail.inputs.values.firstOrNull()?.lineSequence()?.first()?.take(80))
            }
        }
        return matches
    }

    private fun plain(value: Float): String = BigDecimal(value.toString()).toPlainString()

    /** One spelling per figure: Latin digits, no grouping, no trailing zeros. */
    private fun canonical(raw: String): String {
        val latin = buildString {
            raw.forEach { char ->
                when {
                    char.isDigit() -> append(Character.digit(char, 10))
                    char == '.' || char == '\u066B' -> append('.')
                }
            }
        }
        return runCatching { BigDecimal(latin).stripTrailingZeros().toPlainString() }.getOrDefault(latin)
    }
}

/** Asks for one block again, instead of the whole answer. */
object GenerativeUiRegenerate {
    private const val PREFIX = "regen_"

    fun blockId(actionId: String): String? = actionId.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)

    /** Rebuilt from the stored message on the way back, so the text cannot be altered. */
    fun action(block: GenerativeUiBlock, schemaVersion: Int): GenerativeUiAction {
        val type = GenerativeUiComponentCatalog.find(block)?.id?.wireId.orEmpty()
        val heading = block.title?.let { " titled \"$it\"" }.orEmpty()
        return GenerativeUiAction(
            id = PREFIX + block.id,
            fields = mapOf(
                "prompt" to "Rebuild only the $type component$heading from your previous answer. " +
                    "Check its data again with your tools if needed, and reply with that one component.",
            ),
            schemaVersion = schemaVersion,
        )
    }
}
