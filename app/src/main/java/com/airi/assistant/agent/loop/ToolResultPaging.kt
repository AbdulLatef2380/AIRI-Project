package com.airi.assistant.agent.loop

import com.airi.assistant.agent.loop.tool.ToolSchema

/**
 * Keeps a long tool result recoverable. The model sees its head and tail, plus a reference it can
 * pass to [TOOL_NAME] to read the rest. Pages come from the in-memory history of the current run,
 * so nothing new is written to disk or to the trace.
 */
internal object ToolResultPaging {
    const val TOOL_NAME = "read_tool_result"
    const val CONTEXT_LIMIT = 4_000
    /** Leaves room under [CONTEXT_LIMIT] for the page header and the untrusted-data wrapper. */
    const val PAGE_CHARS = 3_400
    private const val HEAD_CHARS = 2_600
    private const val TAIL_CHARS = 1_150

    val SCHEMA = ToolSchema(
        name = TOOL_NAME,
        description = "Read the omitted part of a truncated tool result from this task",
        parameters = mapOf(
            "ref" to ToolSchema.Param("string", "Reference shown in the truncation marker, such as r2"),
            "offset" to ToolSchema.Param("int", "Character position to start from", required = false),
        ),
    )

    val PROMPT_LINE = "\n$TOOL_NAME(ref: string, offset: int optional): ${SCHEMA.description}.\n"

    data class Page(val text: String, val sourceIndex: Int)

    fun refFor(index: Int): String = "r${index + 1}"

    /** [ref] is null when the reader is not offered on this request. */
    fun bounded(result: String, ref: String?): String {
        if (result.length <= CONTEXT_LIMIT) return result
        val headEnd = safeEnd(result, HEAD_CHARS)
        var tailStart = result.length - TAIL_CHARS
        if (result[tailStart].isLowSurrogate()) tailStart++
        val how = if (ref == null) "" else "; call $TOOL_NAME with ref=$ref offset=$headEnd to read them"
        return result.substring(0, headEnd) +
            "\n[… tool_result_truncated omitted=${tailStart - headEnd} chars$how …]\n" +
            result.substring(tailStart)
    }

    /** Returns null when [ref] does not name one of [results]. */
    fun page(results: List<String>, ref: String?, offset: String?): Page? {
        val index = results.indices.firstOrNull { refFor(it) == ref?.trim() } ?: return null
        val text = results[index]
        var start = (offset?.trim()?.toIntOrNull() ?: 0).coerceIn(0, text.length)
        if (start < text.length && text[start].isLowSurrogate()) start--
        val end = safeEnd(text, (start + PAGE_CHARS).coerceAtMost(text.length))
        val next = if (end < text.length) "next offset=$end" else "end of result"
        return Page("[${refFor(index)} chars $start-$end of ${text.length}; $next]\n${text.substring(start, end)}", index)
    }

    /** Never cut a surrogate pair in half. */
    private fun safeEnd(text: String, end: Int): Int =
        if (end in 1 until text.length && text[end - 1].isHighSurrogate()) end - 1 else end
}
