package com.airi.assistant.agent.loop

/**
 * Restates the goal and progress at the end of a long tool loop, so the request is not lost behind
 * many observations. Appended only to a result the model has not seen yet, which keeps the context
 * append-only and the cached prefix intact.
 */
internal object TaskRecitation {
    const val MIN_TOOL_CALLS = 3
    private const val MAX_GOAL_CHARS = 300
    private const val MAX_LIST_CHARS = 150

    fun append(result: String, goal: String, invoked: List<String>, succeeded: List<String>): String {
        if (invoked.size < MIN_TOOL_CALLS || goal.isBlank()) return result
        val done = succeeded.groupingBy { it }.eachCount()
        val missing = invoked.groupingBy { it }.eachCount()
            .mapValues { (name, count) -> count - (done[name] ?: 0) }
            .filterValues { it > 0 }
        return buildString {
            append(result)
            append("\n\n[AIRI task reminder]\nUser request: ")
            append(goal.replace('\n', ' ').take(MAX_GOAL_CHARS))
            append("\nVerified tool calls: ").append(summary(done))
            if (missing.isNotEmpty()) append("\nFailed or unverified: ").append(summary(missing))
        }
    }

    private fun summary(counts: Map<String, Int>): String =
        counts.entries.joinToString(", ") { (name, n) -> if (n > 1) "$name x$n" else name }
            .ifBlank { "none" }.take(MAX_LIST_CHARS)
}
