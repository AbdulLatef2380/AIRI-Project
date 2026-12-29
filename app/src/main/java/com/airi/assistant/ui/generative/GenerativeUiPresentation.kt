package com.airi.assistant.ui.generative

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Pure presentation logic for the native GenUI renderer.
 *
 * Everything here is free of Compose and Android types on purpose: the maths that
 * decides what a chart, a slider or a flow diagram *means* is the part that must
 * never be wrong (a truncated bar axis, a pie that does not add up to 360 degrees,
 * a slider with a million tick marks), so it lives where it can be unit-tested on
 * the JVM. The Compose layer only turns these values into pixels.
 */

/** Number formatting for display (locale aware) and for action prompts (stable ASCII). */
internal object GenerativeUiNumberFormat {
    /** Grouped, at most two decimals, in the user's locale. Never throws, never prints an exponent. */
    fun display(value: Float, locale: Locale = Locale.getDefault()): String {
        if (!value.isFinite()) return "-"
        val normalized = if (abs(value) < 0.005f) 0f else value
        return NumberFormat.getNumberInstance(locale).apply {
            maximumFractionDigits = 2
            minimumFractionDigits = 0
            isGroupingUsed = true
        }.format(normalized.toDouble())
    }

    fun percent(fraction: Float, locale: Locale = Locale.getDefault()): String =
        NumberFormat.getPercentInstance(locale).apply {
            maximumFractionDigits = 1
            minimumFractionDigits = 0
        }.format(fraction.coerceIn(0f, 1f).toDouble())

    /** Machine form used inside staged prompts: ASCII digits, at most four decimals, no exponent. */
    fun plain(value: Float): String {
        if (!value.isFinite()) return "0"
        val decimal = BigDecimal(value.toString()).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros()
        return if (decimal.signum() == 0) "0" else decimal.toPlainString()
    }
}

/** A value axis. [fraction] maps a value to 0..1 and is safe for any input. */
internal data class AxisScale(val low: Float, val high: Float) {
    private val span: Float get() = high - low

    fun fraction(value: Float): Float =
        if (span <= 0f || !value.isFinite()) 0f else ((value - low) / span).coerceIn(0f, 1f)

    val zeroFraction: Float get() = fraction(0f)
}

internal object GenerativeUiRows {
    /** Consecutive stats share a row, two at a time; every other block has its own. */
    fun group(blocks: List<GenerativeUiBlock>): List<List<GenerativeUiBlock>> {
        val rows = mutableListOf<MutableList<GenerativeUiBlock>>()
        blocks.forEach { block ->
            val last = rows.lastOrNull()
            if (block is GenerativeUiBlock.Stat && last != null && last.size < 2 && last.last() is GenerativeUiBlock.Stat) {
                last.add(block)
            } else {
                rows.add(mutableListOf(block))
            }
        }
        return rows
    }
}

internal object GenerativeUiChartMath {
    /**
     * Bars always grow from zero. The previous renderer anchored the axis at the
     * smallest value, which drew the smallest bar with no length at all and made
     * 100 versus 130 look like 0 versus 100%: a misleading chart.
     */
    fun barScale(values: List<Float>): AxisScale {
        val low = min(0f, values.minOrNull() ?: 0f)
        var high = max(0f, values.maxOrNull() ?: 0f)
        if (high - low <= 0f) high = low + 1f
        return AxisScale(low, high)
    }

    /** Lines may use a non-zero baseline; a little headroom keeps points off the frame. */
    fun lineScale(values: List<Float>): AxisScale {
        val low = values.minOrNull() ?: 0f
        val high = values.maxOrNull() ?: 0f
        if (high - low <= 0f) {
            val pad = max(abs(high) * 0.1f, 1f)
            return AxisScale(low - pad, high + pad)
        }
        val pad = (high - low) * 0.08f
        return AxisScale(low - pad, high + pad)
    }

    /** A stored selection can outlive the document it was made on; anything out of range means "none". */
    fun safeSelection(stored: Int, size: Int): Int = if (stored in 0 until size) stored else -1

    fun xFraction(index: Int, count: Int): Float = if (count <= 1) 0.5f else index / (count - 1f)

    fun nearestIndex(xFraction: Float, count: Int): Int =
        if (count <= 1) 0 else (xFraction.coerceIn(0f, 1f) * (count - 1)).roundToInt().coerceIn(0, count - 1)
}

internal data class PieSlice(val index: Int, val startAngle: Float, val sweep: Float, val fraction: Float)

internal object GenerativeUiPieMath {
    /**
     * Slices whose sweeps always add up to exactly 360 degrees. Negative or
     * non-finite values count as zero; an empty result means "nothing to draw".
     */
    fun slices(values: List<Float>, startAngle: Float = -90f): List<PieSlice> {
        val positives = values.map { if (it.isFinite() && it > 0f) it else 0f }
        val total = positives.sumOf { it.toDouble() }
        if (total <= 0.0) return emptyList()
        var cursor = startAngle
        return positives.mapIndexed { index, value ->
            val fraction = (value / total).toFloat()
            val sweep = fraction * 360f
            PieSlice(index, cursor, sweep, fraction).also { cursor += sweep }
        }
    }
}

/**
 * Colour-blind-safe categorical palette (Okabe-Ito). Slices are told apart by hue
 * *and* by the legend beside them, never by transparency alone.
 */
internal object GenerativeUiPalette {
    private val colors = longArrayOf(
        0xFF0072B2, 0xFFE69F00, 0xFF009E73, 0xFFCC79A7,
        0xFF56B4E9, 0xFFD55E00, 0xFFF0E442, 0xFF999999,
    )

    fun argb(index: Int): Long = colors[Math.floorMod(index, colors.size)]
}

/** Slider geometry that cannot explode: tick marks only when they are few and exact. */
internal data class SliderSpec(val min: Float, val max: Float, val step: Float?, val tickSteps: Int) {
    /** Clamps to the range and rounds to the nearest allowed step. */
    fun snap(raw: Float): Float {
        val clamped = raw.coerceIn(min, max)
        val unit = step ?: return clamped
        val count = Math.rint((clamped - min).toDouble() / unit)
        return (min + count * unit).toFloat().coerceIn(min, max)
    }

    companion object {
        const val MAX_TICKS = 20

        fun of(min: Float?, max: Float?, step: Float?): SliderSpec {
            val low = min ?: 0f
            val high = (max ?: 100f).let { if (it > low) it else low + 1f }
            val unit = step?.takeIf { it > 0f && it.isFinite() }
            var ticks = 0
            if (unit != null) {
                val exact = (high - low) / unit
                val rounded = exact.roundToInt()
                // Material draws ticks at equal spacing over the whole range, which only matches
                // the requested step when the range divides evenly; otherwise stay continuous.
                if (rounded in 2..MAX_TICKS && abs(exact - rounded) < 1e-3f) ticks = rounded - 1
            }
            return SliderSpec(low, high, unit, ticks)
        }
    }
}

internal object GenerativeUiDateInput {
    private val iso = Regex("\\d{4}-\\d{2}-\\d{2}")

    /** Strict `YYYY-MM-DD` that also rejects impossible calendar days such as 2026-02-30. */
    fun isValidIsoDate(value: String): Boolean {
        if (!iso.matches(value)) return false
        return try {
            java.time.LocalDate.parse(value)
            true
        } catch (error: java.time.format.DateTimeParseException) {
            false
        }
    }
}

internal enum class GraphDirection { OUTGOING, INCOMING }

internal data class GraphConnection(
    val direction: GraphDirection,
    val otherId: String,
    val otherLabel: String,
    val edgeLabel: String?,
)

internal object GenerativeUiGraphLayout {
    /**
     * Longest-path layering of a small directed graph, top to bottom. Cycles are
     * tolerated: edges that would close a cycle are ignored for *placement* only.
     * Node order inside a layer follows the model's order.
     */
    fun layers(nodes: List<DiagramNode>, edges: List<DiagramEdge>): List<List<DiagramNode>> {
        if (nodes.isEmpty()) return emptyList()
        val indexById = HashMap<String, Int>()
        nodes.forEachIndexed { index, node -> indexById[node.id] = index }
        val outgoing = List(nodes.size) { mutableListOf<Int>() }
        for (edge in edges) {
            val from = indexById[edge.from] ?: continue
            val to = indexById[edge.to] ?: continue
            if (from != to && to !in outgoing[from]) outgoing[from].add(to)
        }
        val state = IntArray(nodes.size) // 0 = new, 1 = on the stack, 2 = finished
        val finished = ArrayList<Int>(nodes.size)
        val acyclic = List(nodes.size) { mutableListOf<Int>() }

        fun visit(node: Int) {
            state[node] = 1
            for (next in outgoing[node]) {
                if (state[next] == 1) continue // back edge
                acyclic[node].add(next)
                if (state[next] == 0) visit(next)
            }
            state[node] = 2
            finished.add(node)
        }
        for (index in nodes.indices) if (state[index] == 0) visit(index)

        val layer = IntArray(nodes.size)
        for (node in finished.asReversed()) {
            for (next in acyclic[node]) if (layer[next] < layer[node] + 1) layer[next] = layer[node] + 1
        }
        val deepest = layer.maxOrNull() ?: 0
        return (0..deepest)
            .map { depth -> nodes.filterIndexed { index, _ -> layer[index] == depth } }
            .filter { it.isNotEmpty() }
    }

    /** Edges touching [nodeId], with human labels instead of raw ids. */
    fun connections(nodeId: String, nodes: List<DiagramNode>, edges: List<DiagramEdge>): List<GraphConnection> {
        val labels = nodes.associate { it.id to it.label }
        return edges.mapNotNull { edge ->
            when (nodeId) {
                edge.from -> GraphConnection(GraphDirection.OUTGOING, edge.to, labels[edge.to] ?: edge.to, edge.label)
                edge.to -> GraphConnection(GraphDirection.INCOMING, edge.from, labels[edge.from] ?: edge.from, edge.label)
                else -> null
            }
        }
    }
}

internal enum class TimelineState { DONE, ACTIVE, PENDING, BLOCKED, NEUTRAL }

internal object GenerativeUiTimelineStatus {
    private val done = setOf(
        "done", "complete", "completed", "finished", "success", "succeeded", "ok", "passed", "resolved",
        "تم", "مكتمل", "مكتملة", "منجز", "منجزة", "ناجح", "ناجحة", "انتهى", "منتهي", "منتهية", "اكتمل", "اكتملت",
    )
    private val active = setOf(
        "active", "in progress", "running", "current", "ongoing", "started",
        "جاري", "جارية", "قيد التنفيذ", "قيد المعالجة", "نشط", "نشطة", "حالي", "حالية", "بدأ",
    )
    private val pending = setOf(
        "pending", "todo", "to do", "planned", "upcoming", "waiting", "queued", "next", "not started",
        "مخطط", "مخططة", "قادم", "قادمة", "لاحقا", "في الانتظار", "قيد الانتظار", "لم يبدأ", "لم تبدأ",
    )
    private val blocked = setOf(
        "blocked", "failed", "error", "cancelled", "canceled", "rejected", "overdue",
        "فشل", "فاشل", "فاشلة", "ملغي", "ملغاة", "محظور", "متعثر", "متعثرة", "خطأ", "مرفوض", "متأخر", "متأخرة",
    )

    /** Free-text status to a visual state. Unknown wording stays neutral rather than guessed. */
    fun classify(status: String?): TimelineState {
        if (status.isNullOrBlank()) return TimelineState.NEUTRAL
        val folded = GenerativeUiTextSanitizer.foldForMatching(status).trim()
        return when {
            matches(folded, blocked) -> TimelineState.BLOCKED
            matches(folded, pending) -> TimelineState.PENDING
            matches(folded, active) -> TimelineState.ACTIVE
            matches(folded, done) -> TimelineState.DONE
            else -> TimelineState.NEUTRAL
        }
    }

    private fun matches(folded: String, tokens: Set<String>): Boolean =
        tokens.any { token ->
            val key = GenerativeUiTextSanitizer.foldForMatching(token)
            folded == key || folded.startsWith("$key ")
        }
}
