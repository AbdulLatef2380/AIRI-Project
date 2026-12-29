package com.airi.assistant.ui.generative

import org.json.JSONArray
import org.json.JSONObject

/**
 * Fixes, without another model call, the near misses small and local models produce: a
 * `json` fence or bare JSON instead of `airi-ui`, a missing closing fence, `version` or block
 * id. It also drops model-authored approval cards, which only AIRI may create. A rewrite is
 * returned only if the strict compiler accepts it; otherwise the answer is left unchanged.
 */
object GenerativeUiAnswerRepair {
    private const val TICKS = "```"
    private val explicitTags = setOf("airi-ui", "airi_ui", "airi")

    fun normalize(original: String): String {
        var answer = original
        var from = 0
        while (true) {
            val open = answer.indexOf(TICKS, from)
            if (open < 0) break
            var payload = open + TICKS.length
            while (payload < answer.length && !answer[payload].isWhitespace() && answer[payload] != '{') payload++
            val tag = answer.substring(open + TICKS.length, payload).lowercase()
            val close = closingFence(answer, payload)
            if (tag in explicitTags || tag == "json") {
                val end = if (close < 0) answer.length else close
                val rewritten = rewrite(answer.substring(payload, end), tag, closed = close >= 0)
                if (rewritten != null) {
                    val rest = if (close < 0) "" else answer.substring(close + TICKS.length)
                    answer = answer.substring(0, open) + rewritten + rest
                    if (close < 0) break
                    from = open + rewritten.length
                    continue
                }
            }
            if (close < 0) break
            from = close + TICKS.length
        }
        if (!answer.contains(TICKS)) rewrite(answer, "json", closed = true)?.let { return it }
        return if (answer == original) original else answer.trim()
    }

    /** Prefers a closer that follows `}`, because JSON strings may contain backticks. */
    private fun closingFence(text: String, start: Int): Int {
        val first = text.indexOf(TICKS, start)
        var candidate = first
        while (candidate >= 0) {
            if (text.substring(start, candidate).trimEnd().endsWith("}")) return candidate
            candidate = text.indexOf(TICKS, candidate + TICKS.length)
        }
        return first
    }

    /** Replacement for the whole fence, or null when nothing should change. */
    private fun rewrite(payload: String, tag: String, closed: Boolean): String? {
        val body = payload.trim()
        if (!body.startsWith("{") || !body.endsWith("}")) return null
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val blocks = root.optJSONArray("blocks") ?: return null
        if (blocks.length() == 0) return null
        val explicit = tag in explicitTags
        // Ordinary JSON the person asked for must stay code.
        if (!explicit && (root.opt("version") as? Number)?.toInt() != 1) return null

        var changed = tag != "airi-ui" || !closed
        val used = (0 until blocks.length()).mapNotNull { blocks.optJSONObject(it)?.optString("id") }.toMutableSet()
        val kept = JSONArray()
        var next = 1
        for (index in 0 until blocks.length()) {
            val block = blocks.optJSONObject(index) ?: return null
            val type = block.optString("type").lowercase()
            if (!explicit && type !in GenerativeUiComponentCatalog.wireIds) return null
            if (type == GenerativeUiComponentId.APPROVAL.wireId) {
                changed = true
                continue
            }
            if (block.optString("id").isBlank()) {
                while ("auto$next" in used) next++
                block.put("id", "auto$next")
                used.add("auto$next")
                changed = true
            }
            kept.put(block)
        }
        if (!root.has("version")) {
            root.put("version", 1)
            changed = true
        }
        if (!changed) return null
        if (kept.length() == 0) return ""
        root.put("blocks", kept)
        val fenced = "${TICKS}airi-ui\n$root\n$TICKS"
        return fenced.takeIf { GenerativeUiCompiler.compileDetailed(it) is GenerativeUiCompileResult.Accepted }
    }
}
