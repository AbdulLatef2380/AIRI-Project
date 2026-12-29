package com.airi.assistant.ui.generative

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sqrt

/**
 * The arithmetic a calculator block may use: numbers, names, + - * / ^, parentheses and a few
 * functions. It is parsed here into closures; nothing is ever evaluated as code.
 */
object GenerativeUiExpression {
    const val MAX_CHARS = 200
    private const val MAX_DEPTH = 24

    class Compiled internal constructor(private val node: (Map<String, Double>) -> Double) {
        /** Null when a name is missing or the result is not a finite number. */
        fun value(names: Map<String, Double>): Double? = node(names).takeIf { it.isFinite() }
    }

    private val functions: Map<String, Pair<Int, (List<Double>) -> Double>> = mapOf(
        "abs" to (1 to { a -> abs(a[0]) }),
        "round" to (1 to { a -> round(a[0]) }),
        "floor" to (1 to { a -> floor(a[0]) }),
        "ceil" to (1 to { a -> ceil(a[0]) }),
        "sqrt" to (1 to { a -> sqrt(a[0]) }),
        "exp" to (1 to { a -> exp(a[0]) }),
        "ln" to (1 to { a -> ln(a[0]) }),
        "min" to (2 to { a -> minOf(a[0], a[1]) }),
        "max" to (2 to { a -> maxOf(a[0], a[1]) }),
        "pow" to (2 to { a -> a[0].pow(a[1]) }),
    )

    /** Null when the text is not valid or refers to a name outside [names]. */
    fun parse(text: String, names: Set<String>): Compiled? {
        if (text.isBlank() || text.length > MAX_CHARS) return null
        return runCatching { Compiled(Parser(text, names).whole()) }.getOrNull()
    }

    private class Parser(private val text: String, private val names: Set<String>) {
        private var at = 0
        private var depth = 0

        fun whole(): (Map<String, Double>) -> Double {
            val node = sum()
            require(peek() == null)
            return node
        }

        private fun peek(): Char? {
            while (at < text.length && text[at].isWhitespace()) at++
            return text.getOrNull(at)
        }

        private fun take(char: Char): Boolean = (peek() == char).also { if (it) at++ }

        private fun sum(): (Map<String, Double>) -> Double {
            require(++depth <= MAX_DEPTH)
            var left = product()
            while (true) {
                val previous = left
                left = when {
                    take('+') -> product().let { right -> { v -> previous(v) + right(v) } }
                    take('-') -> product().let { right -> { v -> previous(v) - right(v) } }
                    else -> break
                }
            }
            depth--
            return left
        }

        private fun product(): (Map<String, Double>) -> Double {
            var left = signed()
            while (true) {
                val previous = left
                left = when {
                    take('*') -> signed().let { right -> { v -> previous(v) * right(v) } }
                    take('/') -> signed().let { right -> { v -> previous(v) / right(v) } }
                    else -> return left
                }
            }
        }

        private fun signed(): (Map<String, Double>) -> Double {
            require(++depth <= MAX_DEPTH)
            val node = if (take('-')) {
                val inner = signed()
                val negated: (Map<String, Double>) -> Double = { v -> -inner(v) }
                negated
            } else {
                power()
            }
            depth--
            return node
        }

        private fun power(): (Map<String, Double>) -> Double {
            val base = atom()
            if (!take('^')) return base
            val exponent = signed()
            return { v -> base(v).pow(exponent(v)) }
        }

        private fun atom(): (Map<String, Double>) -> Double {
            val first = requireNotNull(peek())
            if (first == '(') {
                at++
                val inner = sum()
                require(take(')'))
                return inner
            }
            val start = at
            if (first.isDigit() || first == '.') {
                while (at < text.length && (text[at].isDigit() || text[at] == '.')) at++
                val number = text.substring(start, at).toDouble()
                return { _ -> number }
            }
            require(first.isLetter() || first == '_')
            while (at < text.length && (text[at].isLetterOrDigit() || text[at] == '_')) at++
            val name = text.substring(start, at)
            if (take('(')) {
                val (arity, apply) = requireNotNull(functions[name])
                val arguments = mutableListOf(sum())
                while (take(',')) arguments.add(sum())
                require(take(')') && arguments.size == arity)
                return { v -> apply(arguments.map { it(v) }) }
            }
            require(name in names)
            return { v -> v[name] ?: Double.NaN }
        }
    }
}

/** Evaluates a calculator block for the current slider positions. */
object GenerativeUiCalculator {
    const val CHART_POINTS = 41

    fun inputValues(block: GenerativeUiBlock.Calculator, stored: Map<String, String>): Map<String, Double> =
        block.inputs.associate { input ->
            val chosen = stored[input.id]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: input.initial
            input.id to chosen.coerceIn(input.min, input.max)
        }

    /** Outputs in order, so a later one may use an earlier one. */
    fun outputs(block: GenerativeUiBlock.Calculator, inputs: Map<String, Double>): Map<String, Double?> {
        val names = inputs.toMutableMap()
        return block.outputs.associate { output ->
            val value = GenerativeUiExpression.parse(output.expression, names.keys + block.outputs.map { it.id })?.value(names)
            names[output.id] = value ?: Double.NaN
            output.id to value
        }
    }

    /** The chart's y values while its x input sweeps its range and the other inputs stay put. */
    fun series(block: GenerativeUiBlock.Calculator, inputs: Map<String, Double>): List<Double?> {
        val chart = block.chart ?: return emptyList()
        val x = block.inputs.first { it.id == chart.x }
        return (0 until CHART_POINTS).map { step ->
            val at = x.min + (x.max - x.min) * step / (CHART_POINTS - 1)
            outputs(block, inputs + (x.id to at))[chart.y]
        }
    }

    /** Rounds a slider position onto the input's step, counted from its minimum. */
    fun snap(input: CalculatorInput, raw: Double): Double {
        val step = input.step ?: return raw.coerceIn(input.min, input.max)
        return (input.min + round((raw - input.min) / step) * step).coerceIn(input.min, input.max)
    }

    fun format(value: Double?, decimals: Int): String {
        if (value == null) return "—"
        val text = String.format(java.util.Locale.US, "%,.${decimals}f", value)
        return if (text.startsWith("-") && text.all { it == '-' || it == '0' || it == '.' || it == ',' }) text.drop(1) else text
    }
}
