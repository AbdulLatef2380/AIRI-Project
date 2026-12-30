package com.airi.assistant.attachments

/**
 * The layouts of a themed deck. One description is drawn twice, by [PptxGenerator] into the file and
 * by the gallery on screen, so the preview cannot drift from what the owner gets.
 *
 * Positions are EMU on a 16:9 slide, with x measured from where reading starts.
 */
internal object SlideDesign {
    const val WIDTH = 12192000L
    const val HEIGHT = 6858000L

    enum class Layout { COVER, STATS, CARDS, LIST }

    enum class Ink { TEXT, ACCENT }

    /** A filled shape; [alpha] is a percentage. */
    data class Block(val x: Long, val y: Long, val w: Long, val h: Long, val alpha: Int = 100)

    /** [line] is an index into the slide's body lines, or -1 for text made here. */
    data class Words(
        val x: Long, val y: Long, val w: Long, val h: Long,
        val text: String, val points: Int, val ink: Ink = Ink.TEXT, val line: Int = -1,
    )

    data class Page(
        val layout: Layout,
        val title: Words,
        val blocks: List<Block>,
        /** Empty for [Layout.LIST], whose lines stay in one body box. */
        val words: List<Words>,
    )

    private const val MARGIN = 838200L
    private const val INNER = WIDTH - 2 * MARGIN
    private const val GAP = 228600L
    private val SPLIT = Regex("\\s*[:：|]\\s*|\\s+[—–]\\s+")

    /** A figure and what it measures, from "label: figure" or "figure: label". */
    fun stat(line: String): Pair<String, String>? {
        val parts = line.split(SPLIT, limit = 2).map { it.trim() }
        if (parts.size != 2 || parts.any { it.isEmpty() }) return null
        fun figure(s: String) = s.length <= 10 && s.any { it.isDigit() }
        val (value, label) = when {
            figure(parts[0]) -> parts[0] to parts[1]
            figure(parts[1]) -> parts[1] to parts[0]
            else -> return null
        }
        return if (label.length <= 60) value to label else null
    }

    fun layoutOf(index: Int, lines: List<String>): Layout = when {
        index == 0 && lines.size <= 4 && lines.sumOf { it.length } <= 240 -> Layout.COVER
        lines.size in 2..4 && lines.all { stat(it) != null } -> Layout.STATS
        lines.size in 3..4 && lines.all { it.length <= 90 } -> Layout.CARDS
        else -> Layout.LIST
    }

    fun page(index: Int, title: String, lines: List<String>): Page {
        val layout = layoutOf(index, lines)
        if (layout == Layout.COVER) return Page(
            layout,
            Words(MARGIN, 1828800L, 9144000L, 2286000L, title, if (title.length > 40) 40 else 54),
            // A short rule over the title and a band down the far edge.
            listOf(Block(MARGIN, 1554480L, 914400L, 91440L), Block(WIDTH - 320040L, 0, 320040L, HEIGHT)),
            lines.mapIndexed { i, text -> Words(MARGIN, 4297680L + i * 420000L, 9144000L, 420000L, text, 20, line = i) },
        )
        val heading = Words(MARGIN, 365760L, INNER, 1188720L, title, if (title.length > 45) 28 else 36)
        val rule = Block(MARGIN, 1645920L, 640080L, 73152L)
        return when (layout) {
            Layout.STATS -> {
                val column = (INNER - GAP * (lines.size - 1)) / lines.size
                val words = lines.flatMapIndexed { i, text ->
                    val (value, label) = stat(text)!!
                    val x = MARGIN + i * (column + GAP)
                    listOf(
                        Words(x, 2651760L, column, 914400L, value, if (value.length > 6) 36 else 48, Ink.ACCENT, i),
                        Words(x, 3749040L, column, 1371600L, label, 18, line = i),
                    )
                }
                val ticks = lines.indices.map { Block(MARGIN + it * (column + GAP) + 91440L, 2468880L, 457200L, 54864L) }
                Page(layout, heading, listOf(rule) + ticks, words)
            }
            Layout.CARDS -> {
                val across = if (lines.size == 4) 2 else 3
                val down = if (lines.size == 4) 2 else 1
                val width = (INNER - GAP * (across - 1)) / across
                val height = if (down == 2) (4114800L - GAP) / 2 else 2743200L
                val cards = lines.indices.map {
                    Block(MARGIN + (it % across) * (width + GAP), 2011680L + (it / across) * (height + GAP), width, height, 12)
                }
                val words = lines.flatMapIndexed { i, text ->
                    val card = cards[i]
                    listOf(
                        Words(card.x + 91440L, card.y + 91440L, 914400L, 548640L, "${i + 1}", 24, Ink.ACCENT),
                        Words(card.x + 91440L, card.y + 640080L, width - 182880L, height - 731520L, text, 20, line = i),
                    )
                }
                Page(layout, heading, listOf(rule) + cards, words)
            }
            else -> Page(layout, heading, listOf(rule), emptyList())
        }
    }
}
