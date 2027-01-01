package com.airi.assistant.agent.scheduler

/**
 * Decides which executor handles a task typed on the scheduled-tasks screen.
 *
 * The screen takes free text, so only an explicit request may reach a tool agent: the productivity
 * agent treats text it cannot classify as "create a calendar event". Everything else is answered by
 * the model on this device.
 */
object ScheduledDispatchPolicy {
    const val AGENT_ID = "scheduled_task_agent"
    const val PRODUCTIVITY_AGENT_ID = "productivity_agent"
    const val RESEARCH_AGENT_ID = "research_agent"

    /** "productivity" is what earlier builds saved; no agent was ever registered under it. */
    fun resolveAgentId(stored: String): String = if (stored == "productivity") AGENT_ID else stored

    private val productivity = Regex(
        "what(?:'s| is) on my calendar|today's events|upcoming events|search my (?:calendar|events)|" +
            "\\badd to my calendar\\b|\\bcreate (?:an? )?event\\b|\\bschedule (?:a|an) (?:meeting|appointment|event)\\b|" +
            "^\\s*(?:note down|write down|add (?:a )?task|todo)\\b",
        RegexOption.IGNORE_CASE
    )
    private val research = Regex(
        "^\\s*(?:search(?: for| the web)?|look up|research)\\b|\\blatest news\\b",
        RegexOption.IGNORE_CASE
    )

    /** The tool agent for [input], or null when the local model should answer. */
    fun toolAgentFor(input: String): String? = when {
        productivity.containsMatchIn(input) -> PRODUCTIVITY_AGENT_ID
        research.containsMatchIn(input) -> RESEARCH_AGENT_ID
        else -> null
    }
}
