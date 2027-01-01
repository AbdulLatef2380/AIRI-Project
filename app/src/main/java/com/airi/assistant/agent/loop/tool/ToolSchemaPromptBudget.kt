package com.airi.assistant.agent.loop.tool

/** Keeps prompt exposure and the AgentLoop dispatch allowlist identical under context pressure. */
object ToolSchemaPromptBudget {
    data class Selection(
        val tools: List<ToolSchema>,
        val promptBlock: String,
        val omittedCount: Int,
        val omittedToolNames: List<String> = emptyList(),
        val requiredButOmittedToolNames: List<String> = emptyList(),
    )

    fun select(
        tools: List<ToolSchema>,
        maxChars: Int,
        requiredToolNames: Set<String> = tools.filter { it.requiredForRequest }.map { it.name }.toSet(),
    ): Selection {
        val budget = maxChars.coerceAtLeast(0)
        val header = "AVAILABLE TOOLS:\n"
        if (tools.isEmpty()) return Selection(emptyList(), header, 0)
        if (budget < header.length) return Selection(
            emptyList(),
            "AVAILABLE TOOLS:".take(budget),
            tools.size,
            tools.map { it.name },
            tools.map { it.name }.filter { it in requiredToolNames },
        )

        val orderedTools = tools.sortedWith(compareByDescending<ToolSchema> { it.name in requiredToolNames })
        val selected = mutableListOf<ToolSchema>()
        val selectedChunks = mutableListOf<String>()
        var length = header.length
        val footerReserve = OMITTED_SUFFIX_RESERVE
        orderedTools.forEachIndexed { index, tool ->
            val chunk = renderTool(tool)
            val hasLaterCandidate = index < orderedTools.lastIndex
            val required = tool.name in requiredToolNames
            // Required tools remain visible even when their verbose schema would consume
            // the budget. The compact form is still truthful; dispatch validates the full
            // contract independently before execution.
            // A small on-device window cannot hold full schemas: keep the tool with a
            // one-line signature instead of hiding it from the model.
            val overflows = length + chunk.length + OMITTED_SUFFIX_RESERVE > budget
            // Required tools also keep their parameter meanings when that still fits, so a small
            // model does not have to guess what a field is for.
            val signature = if (overflows && budget < SMALL_WINDOW_CHARS) {
                val rich = renderSignature(tool, withParameterHints = required)
                if (length + rich.length + OMITTED_SUFFIX_RESERVE <= budget) rich
                else renderSignature(tool, withParameterHints = false)
            } else null
            // A required tool cut to its signature keeps the content format, or a small
            // on-device model writes the whole deck as one slide.
            val hinted = if (required && signature != null) FORMAT_HINTS[tool.name]?.let { signature + it } else null
            val effectiveChunk = when {
                hinted != null && length + hinted.length + OMITTED_SUFFIX_RESERVE <= budget -> hinted
                signature != null && length + signature.length + OMITTED_SUFFIX_RESERVE <= budget -> signature
                required && length + chunk.length > budget -> renderRequiredToolCompact(tool, budget - length)
                else -> chunk
            }
            val reserve = if (required) 0
                else if (hasLaterCandidate) footerReserve else 0
            if (effectiveChunk.contains(tool.name) && length + effectiveChunk.length + reserve <= budget) {
                selected += tool
                selectedChunks += effectiveChunk
                length += effectiveChunk.length
            }
        }

        var omitted = orderedTools.size - selected.size
        var block = header + selectedChunks.joinToString("")
        if (omitted > 0) {
            val suffix = "[${omitted} tool schemas omitted by the context budget; omitted tools are not available in this request.]\n"
            while (block.length + suffix.length > budget && selected.any { it.name !in requiredToolNames }) {
                val removable = selected.indexOfLast { it.name !in requiredToolNames }
                selected.removeAt(removable)
                selectedChunks.removeAt(removable)
                omitted++
                block = header + selectedChunks.joinToString("")
            }
            val finalSuffix = "[${omitted} tool schemas omitted by context budget; omitted tools are not available in this request.]\n"
            block += finalSuffix.take((budget - block.length).coerceAtLeast(0))
        }
        return Selection(
            tools = selected,
            promptBlock = block,
            omittedCount = omitted,
            omittedToolNames = orderedTools.map { it.name }.filterNot { name -> selected.any { it.name == name } },
            requiredButOmittedToolNames = orderedTools.map { it.name }
                .filter { it in requiredToolNames && selected.none { tool -> tool.name == it } },
        )
    }

    private fun renderTool(tool: ToolSchema): String = buildString {
        append("• ${tool.name}: ${tool.description}\n")
        if (tool.parameters.isNotEmpty()) {
            append("  Parameters: ${tool.parameters.entries.joinToString(", ") {
                val parameter = it.value
                buildString {
                    append("${it.key} (${parameter.type}${if (parameter.required) ", required" else ""})")
                    parameter.description.takeIf(String::isNotBlank)?.let { description -> append(": $description") }
                    val constraints = buildList {
                        parameter.minLength?.let { add("minLength=$it") }
                        parameter.maxLength?.let { add("maxLength=$it") }
                        parameter.minInt?.let { add("min=$it") }
                        parameter.maxInt?.let { add("max=$it") }
                        parameter.minNumber?.let { add("min=$it") }
                        parameter.maxNumber?.let { add("max=$it") }
                        if (parameter.allowedValues.isNotEmpty()) add("oneOf=${parameter.allowedValues.sorted().joinToString("|")}")
                        if (parameter.allowedSchemes.isNotEmpty()) add("schemes=${parameter.allowedSchemes.sorted().joinToString("|")}")
                    }
                    if (constraints.isNotEmpty()) append(" [${constraints.joinToString(", ")}]")
                }
            }}\n")
        }
    }

    /** `name(required*, optional)`: enough to call the tool; dispatch validates the rest. */
    private fun renderSignature(tool: ToolSchema, withParameterHints: Boolean = false): String {
        val arguments = tool.parameters.entries.joinToString(", ") { (name, parameter) ->
            val mark = if (parameter.required) "*" else ""
            "$name$mark:${parameter.type}"
        }
        val hints = if (withParameterHints) {
            tool.parameters.entries
                .filter { it.value.description.isNotBlank() }
                .joinToString("") { (name, parameter) ->
                    "  $name: ${parameter.description.take(PARAMETER_HINT_CHARS)}\n"
                }
        } else ""
        return "• ${tool.name}($arguments): ${tool.description.substringBefore('.').take(60)}\n$hints"
    }

    private fun renderRequiredToolCompact(tool: ToolSchema, remaining: Int): String {
        if (remaining <= 0) return ""
        val minimal = "• ${tool.name} [required for this request]\n"
        if (minimal.length <= remaining) return minimal
        return minimal.take(remaining)
    }

    private val FORMAT_HINTS = mapOf(
        "generate_presentation" to
            "  content format: separate slides with a --- line; first line = title, next lines = bullets.\n",
    )

    private const val OMITTED_SUFFIX_RESERVE = 110
    private const val SMALL_WINDOW_CHARS = 4_000
    private const val PARAMETER_HINT_CHARS = 90
}
