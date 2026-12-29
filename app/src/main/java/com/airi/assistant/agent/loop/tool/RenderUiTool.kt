package com.airi.assistant.agent.loop.tool

import com.airi.assistant.ui.generative.GenerativeUiBlock
import com.airi.assistant.ui.generative.GenerativeUiCompileResult
import com.airi.assistant.ui.generative.GenerativeUiCompiler
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure adapter for the model-facing render_ui tool.
 *
 * It never renders Compose directly and never executes an action. It validates the
 * document with the same compiler used by the fallback fence path, then returns a
 * canonical fenced representation (one fence, or one per `[[ui:id]]` marker in `text`) for the
 * normal assistant response pipeline.
 */
object RenderUiTool {
    sealed interface Result {
        data class Accepted(val content: String, val blockCount: Int) : Result
        data class Rejected(val reason: String) : Result
    }

    fun render(document: String, text: String? = null): Result {
        val raw = document.trim()
        if (raw.isBlank() || raw.contains("```airi-ui", ignoreCase = true)) {
            return Result.Rejected("document must be JSON without an airi-ui fence")
        }
        val candidate = "```airi-ui\n$raw\n```"
        return when (val compiled = GenerativeUiCompiler.compileDetailed(candidate)) {
            is GenerativeUiCompileResult.Accepted -> {
                // Approval cards are authored by AIRI only; the model-facing route must not forge one.
                if (compiled.value.document.blocks.any { it is GenerativeUiBlock.Approval }) {
                    return Result.Rejected("approval blocks are reserved for AIRI; remove it and call render_ui once more, or answer in plain text")
                }
                val prose = text?.trim().orEmpty()
                val count = compiled.value.document.blocks.size
                when {
                    MARKER.containsMatchIn(prose) -> place(raw, prose, count)
                    prose.isEmpty() -> Result.Accepted(candidate, count)
                    else -> Result.Accepted("$prose\n\n$candidate", count)
                }
            }
            is GenerativeUiCompileResult.Rejected -> Result.Rejected(
                // Name the problem so the model can fix it: reason, how to fix that class of
                // error, and the first concrete violation the compiler found.
                buildString {
                    append("GenUI document rejected: ").append(compiled.reason.name.lowercase())
                    append(" - ").append(com.airi.assistant.agent.loop.GenerativeUiRepairPolicy.hint(compiled.reason))
                    compiled.detail?.let { append(" (detail: ").append(it).append(')') }
                    append(". Fix this and call render_ui once more, or answer in plain text.")
                },
            )
        }
    }

    /** `[[ui:<blockId>]]` in `text` marks where that block is drawn. */
    private val MARKER = Regex("\\[\\[ui:([A-Za-z0-9_-]+)]]")

    /**
     * Splits the validated document into one fence per marker, so blocks sit between the
     * paragraphs they illustrate. Blocks without a marker follow the text in one last fence.
     */
    private fun place(raw: String, prose: String, blockCount: Int): Result {
        fun retry(problem: String) = Result.Rejected("$problem. Fix this and call render_ui once more, or answer in plain text.")
        if (prose.contains("```airi-ui", ignoreCase = true)) return retry("text must not contain airi-ui fences")
        val root = JSONObject(raw)
        val array = root.getJSONArray("blocks")
        val pending = LinkedHashMap<String, JSONObject>()
        for (index in 0 until array.length()) {
            val block = array.getJSONObject(index)
            pending[block.getString("id").trim()] = block
        }
        val parts = mutableListOf<String>()
        var headed = false
        fun fence(blocks: List<JSONObject>): String {
            val document = JSONObject().put("version", 1)
            // The document heading belongs to the first surface only.
            if (!headed) {
                listOf("title", "description").forEach { key -> root.opt(key)?.let { document.put(key, it) } }
                headed = true
            }
            document.put("blocks", JSONArray().also { list -> blocks.forEach { list.put(it) } })
            return "```airi-ui\n$document\n```"
        }
        var cursor = 0
        for (match in MARKER.findAll(prose)) {
            val before = prose.substring(0, match.range.first)
            // A marker quoted inside a code block is code, not a placement.
            if (before.split("```").size % 2 == 0) continue
            val id = match.groupValues[1]
            val block = pending.remove(id) ?: return retry("marker [[ui:$id]] names no unused block id")
            prose.substring(cursor, match.range.first).trim().takeIf { it.isNotEmpty() }?.let { parts += it }
            parts += fence(listOf(block))
            cursor = match.range.last + 1
        }
        prose.substring(cursor).trim().takeIf { it.isNotEmpty() }?.let { parts += it }
        if (pending.isNotEmpty()) parts += fence(pending.values.toList())
        val content = parts.joinToString("\n\n")
        val check = GenerativeUiCompiler.compileDetailed(content)
        return if (check is GenerativeUiCompileResult.Accepted && check.value.document.blocks.size == blockCount) {
            Result.Accepted(content, blockCount)
        } else {
            retry("the text could not be combined with the blocks; keep code fences in it closed")
        }
    }
}
