package com.airi.assistant.attachments

/**
 * RFC 4180-style parser shared by the XLSX writer and the CSV/TSV verifier.
 * Quoted fields may contain delimiters, doubled quotes and line breaks, so a
 * cell with several lines stays one cell instead of splitting into rows.
 */
internal object DelimitedText {
    class Parsed(val rows: List<List<String>>, val error: String?)

    /** TAB when the first non-blank physical line contains one, otherwise comma. */
    fun detectDelimiter(content: String): Char {
        val first = content.lineSequence().firstOrNull { it.isNotBlank() } ?: return ','
        return if ('\t' in first) '\t' else ','
    }

    fun parse(content: String, delimiter: Char): Parsed {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        while (index < content.length) {
            val c = content[index]
            if (quoted) {
                if (c == '"') {
                    if (index + 1 < content.length && content[index + 1] == '"') {
                        cell.append('"')
                        index++
                    } else {
                        quoted = false
                    }
                } else {
                    cell.append(c)
                }
            } else if (c == '"' && cell.isEmpty()) {
                quoted = true
            } else if (c == delimiter) {
                row.add(cell.toString())
                cell.setLength(0)
            } else if (c == '\n') {
                row.add(cell.toString())
                cell.setLength(0)
                rows.add(row)
                row = ArrayList()
            } else if (c != '\r') {
                cell.append(c)
            }
            index++
        }
        if (quoted) return Parsed(emptyList(), "Delimited artifact contains an unterminated quoted field")
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row.add(cell.toString())
            rows.add(row)
        }
        val meaningful = rows.filterNot { it.size == 1 && it[0].isBlank() }
        return Parsed(meaningful, null)
    }

    /** Returns a problem description, or null when every row has the same column count. */
    fun validate(content: String, delimiter: Char): String? {
        val parsed = parse(content, delimiter)
        parsed.error?.let { return it }
        if (parsed.rows.isEmpty()) return "CSV/TSV content must not be empty"
        val width = parsed.rows.first().size
        val bad = parsed.rows.indexOfFirst { it.size != width }
        return if (bad >= 0) "Delimited artifact rows have inconsistent column counts (row ${bad + 1} has ${parsed.rows[bad].size}, expected $width)" else null
    }

    /** Serializes rows back to delimited text; fields with the delimiter, quotes or line breaks are quoted. */
    fun format(rows: List<List<String>>, delimiter: Char): String = rows.joinToString("\n") { row ->
        row.joinToString(delimiter.toString()) { cell ->
            if (cell.any { it == delimiter || it == '"' || it == '\n' || it == '\r' }) "\"" + cell.replace("\"", "\"\"") + "\"" else cell
        }
    }
}
