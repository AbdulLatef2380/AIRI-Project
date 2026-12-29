package com.airi.assistant.ui.generative

import org.json.JSONArray
import org.json.JSONObject

/**
 * Turns a half-streamed answer into something drawable: closed fences are kept, and the fence
 * still being written is replaced by the blocks that are already complete and valid. The result
 * is a read-only draft; the finished message is compiled again by the strict path.
 */
object GenerativeUiStreamParser {
    private const val TICKS = "```"
    private const val TAG = "airi-ui"

    /** The draft surfaces, or null while there is nothing to draw yet. */
    fun preview(partial: String): CompiledGenerativeUi? =
        (GenerativeUiCompiler.compileDraft(project(partial)) as? GenerativeUiCompileResult.Accepted)?.value

    fun project(partial: String): String {
        val open = GenerativeUiCompiler.openFence(partial) ?: return withoutPartialOpener(partial)
        val head = partial.substring(0, open.first)
        val document = completedDocument(partial.substring(open.second)) ?: return head
        return "$head${TICKS}$TAG\n$document\n$TICKS"
    }

    /** "```airi-u" at the very end is an opener still arriving, not a code block to show. */
    private fun withoutPartialOpener(text: String): String {
        val last = text.lastIndexOf(TICKS)
        if (last < 0 || !TAG.startsWith(text.substring(last + TICKS.length).lowercase())) return text
        // An even number of earlier fences means this one opens rather than closes.
        return if (text.substring(0, last).split(TICKS).size % 2 == 1) text.substring(0, last) else text
    }

    private class Root(val header: Map<String, String>, val blocks: List<String>)

    private fun completedDocument(payload: String): String? {
        val root = scan(payload)
        if (root.header["version"]?.let { it != "1" } == true) return null
        val accepted = JSONArray()
        var document: String? = null
        for (raw in root.blocks) {
            if (accepted.length() >= GenerativeUiLimits.MAX_BLOCKS) break
            val block = runCatching { JSONObject(raw) }.getOrNull() ?: continue
            val candidate = JSONObject().put("version", 1)
            listOf("title", "description").forEach { key ->
                root.header[key]?.let { quoted ->
                    runCatching { JSONObject("{\"v\":$quoted}").getString("v") }.getOrNull()?.let { candidate.put(key, it) }
                }
            }
            val blocks = JSONArray()
            for (index in 0 until accepted.length()) blocks.put(accepted.get(index))
            blocks.put(block)
            val text = candidate.put("blocks", blocks).toString()
            if (GenerativeUiCompiler.compileDraft("${TICKS}$TAG\n$text\n$TICKS") is GenerativeUiCompileResult.Accepted) {
                accepted.put(block)
                document = text
            }
        }
        return document
    }

    /** One pass over unfinished JSON: the root's header values and every finished block object. */
    private fun scan(json: String): Root {
        val header = mutableMapOf<String, String>()
        val blocks = mutableListOf<String>()
        var depth = 0
        var inString = false
        var escaped = false
        var stringStart = 0
        var key: String? = null
        var awaitingValue = false
        var inBlocks = false
        var blockStart = -1
        for (index in json.indices) {
            val char = json[index]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (char == '\\') {
                    escaped = true
                } else if (char == '"') {
                    inString = false
                    if (depth == 1) {
                        val literal = json.substring(stringStart, index + 1)
                        if (awaitingValue) {
                            key?.let { header[it] = literal }
                            awaitingValue = false
                        } else {
                            key = literal.substring(1, literal.length - 1)
                        }
                    }
                }
                continue
            }
            when (char) {
                '"' -> { inString = true; stringStart = index }
                ':' -> if (depth == 1) {
                    awaitingValue = true
                    if (key == "version") {
                        val digits = json.substring(index + 1).trimStart().takeWhile { it.isDigit() || it == '.' }
                        header["version"] = digits.ifEmpty { "1" }
                    }
                }
                ',' -> if (depth == 1) awaitingValue = false
                '{', '[' -> {
                    if (depth == 1 && char == '[' && key == "blocks") inBlocks = true
                    if (depth == 2 && inBlocks && char == '{') blockStart = index
                    depth++
                    if (depth > 1) awaitingValue = false
                }
                '}', ']' -> {
                    depth--
                    if (inBlocks && depth == 2 && char == '}' && blockStart >= 0) {
                        blocks += json.substring(blockStart, index + 1)
                        blockStart = -1
                    }
                    if (depth == 1) inBlocks = false
                }
            }
        }
        return Root(header, blocks)
    }
}
