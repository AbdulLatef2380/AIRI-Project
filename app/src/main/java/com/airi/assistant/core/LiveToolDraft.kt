package com.airi.assistant.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A file as the model is writing it, before the call is complete. Memory only, never saved. */
data class ToolDraft(
    val fileName: String,
    /** The end of the file written so far. */
    val tail: String,
    val lines: Int,
    /** True when [tail] does not start at the beginning of the file. */
    val cut: Boolean,
    /** The content string has closed: the model finished writing it, nothing has run yet. */
    val complete: Boolean,
)

/** Reads a string member out of JSON that may stop anywhere, as streamed tool arguments do. */
object PartialToolArgs {
    data class Field(val value: String, val complete: Boolean)

    fun stringField(json: CharSequence, names: List<String>): Field? {
        for (name in names) {
            // Inside another string the quotes would be escaped, so this only matches a real member.
            val start = Regex("\"${Regex.escape(name)}\"\\s*:\\s*\"").find(json)?.range?.last?.plus(1) ?: continue
            return decode(json, start)
        }
        return null
    }

    private fun decode(json: CharSequence, start: Int): Field {
        val out = StringBuilder()
        var i = start
        while (i < json.length) {
            val c = json[i]
            if (c == '"') return Field(out.toString(), complete = true)
            if (c != '\\') {
                out.append(c)
                i++
                continue
            }
            val escaped = json.getOrNull(i + 1) ?: break
            if (escaped == 'u') {
                if (i + 6 > json.length) break
                json.substring(i + 2, i + 6).toIntOrNull(16)?.let { out.append(it.toChar()) }
                i += 6
                continue
            }
            out.append(
                when (escaped) {
                    'n' -> '\n'
                    't' -> '\t'
                    'r' -> '\r'
                    'b' -> '\b'
                    'f' -> '\u000C'
                    else -> escaped
                },
            )
            i += 2
        }
        return Field(out.toString(), complete = false)
    }
}

object LiveToolDraftStore {
    private const val TOOL = "write_file"
    private const val MIN_INTERVAL_MS = 150L
    const val MAX_TAIL_CHARS = 8_000
    private val FILE_KEYS = listOf("filename", "file_name", "file_path", "filepath", "path", "name")
    private val CONTENT_KEYS = listOf("content", "text", "data", "code", "contents")

    private val _drafts = MutableStateFlow<Map<String, ToolDraft>>(emptyMap())
    /** Keyed by execution id. */
    val drafts: StateFlow<Map<String, ToolDraft>> = _drafts.asStateFlow()
    private val publishedAt = HashMap<String, Long>()

    /**
     * [toolName] and [json] come from a provider that streams arguments apart from text. With a null
     * [toolName], [json] is the raw reply of a model that writes its tool call as text.
     */
    @Synchronized
    fun publish(executionId: String, toolName: String?, json: CharSequence, nowMs: Long, redact: (String) -> String) {
        if (toolName != null && toolName != TOOL) return
        val last = publishedAt[executionId]
        // Checked before any scan of a long reply. The closing delta is never dropped, or the card
        // would stay one step behind.
        if (last != null && nowMs - last < MIN_INTERVAL_MS && !json.trimEnd().endsWith('}')) return
        val args: CharSequence = if (toolName != null) json else {
            if (json.indexOf("\"tool_call") < 0) return
            val at = json.lastIndexOf("\"$TOOL\"")
            if (at < 0) return
            json.subSequence(at + TOOL.length + 2, json.length)
        }
        val content = PartialToolArgs.stringField(args, CONTENT_KEYS) ?: return
        publishedAt[executionId] = nowMs
        val draft = ToolDraft(
            fileName = PartialToolArgs.stringField(args, FILE_KEYS)?.value?.substringAfterLast('/')?.take(120).orEmpty(),
            // Redact a wider window than is kept, so a secret is not cut in two before it is matched.
            tail = redact(content.value.takeLast(MAX_TAIL_CHARS + 2_000)).takeLast(MAX_TAIL_CHARS),
            lines = if (content.value.isEmpty()) 0 else content.value.count { it == '\n' } + 1,
            cut = content.value.length > MAX_TAIL_CHARS,
            complete = content.complete,
        )
        _drafts.update { it + (executionId to draft) }
    }

    @Synchronized
    fun clear(executionId: String) {
        publishedAt.remove(executionId)
        _drafts.update { it - executionId }
    }
}
