package com.airi.assistant.ui.screens

/** The [bracketed] gaps a ready request leaves for its owner. */
internal object TemplateBlanks {
    private val BLANK = Regex("\\[([^\\[\\]\n]{1,40})\\]")
    const val VALUE_LIMIT = 60

    fun names(text: String): List<String> = BLANK.findAll(text).map { it.groupValues[1] }.distinct().toList()

    /** Fills the gaps in the order [names] lists them; an empty answer leaves its gap in place. */
    fun fill(text: String, values: List<String>): String {
        val order = names(text)
        return BLANK.replace(text) { match ->
            val value = values.getOrNull(order.indexOf(match.groupValues[1])).orEmpty()
                .replace(Regex("[\\[\\]\\s]+"), " ").trim().take(VALUE_LIMIT)
            value.ifEmpty { match.value }
        }
    }
}
