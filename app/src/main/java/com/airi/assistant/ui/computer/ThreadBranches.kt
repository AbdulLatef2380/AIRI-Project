package com.airi.assistant.ui.computer

/** A stretch of the thread: the main one ([agent] null) or one sub-agent's branch. */
data class ThreadSegment<T>(val agent: String?, val steps: List<T>)

/**
 * Keeps the main thread in order and gathers each sub-agent's steps into one branch where it first
 * appeared, so agents working in parallel do not interleave.
 */
fun <T> branchSteps(steps: List<T>, agentOf: (T) -> String?): List<ThreadSegment<T>> {
    val segments = mutableListOf<Pair<String?, MutableList<T>>>()
    val branches = HashMap<String, MutableList<T>>()
    steps.forEach { step ->
        val agent = agentOf(step)
        when {
            agent == null -> {
                val last = segments.lastOrNull()
                if (last != null && last.first == null) last.second.add(step)
                else segments.add(null to mutableListOf(step))
            }
            agent in branches -> branches.getValue(agent).add(step)
            else -> mutableListOf(step).also { branches[agent] = it; segments.add(agent to it) }
        }
    }
    return segments.map { ThreadSegment(it.first, it.second) }
}
