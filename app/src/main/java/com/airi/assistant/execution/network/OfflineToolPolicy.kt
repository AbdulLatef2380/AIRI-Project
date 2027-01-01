package com.airi.assistant.execution.network

/**
 * Which agent tools need internet, and what to tell the model when the device is offline.
 *
 * Pure Kotlin with no Android types, so the rule is unit-testable on the JVM. The dispatcher
 * asks [refusalFor] before running a tool; local tools are never refused here.
 */
object OfflineToolPolicy {

    /** Tools whose result cannot come from the device alone. */
    val NETWORK_TOOLS: Set<String> = setOf("web_search", "fetch_url", "browser_agent")

    /**
     * Returns the message handed back to the model when [toolName] must not run now, or null
     * when it may run. The message names the tool and tells the model not to retry, so the
     * answer can come from the conversation or memory and the user hears that the step needs a
     * connection.
     */
    /** What the model should do instead of a network tool while offline. */
    private val ALTERNATIVES: Map<String, String> = mapOf(
        "web_search" to "use memory_recall for facts the user told you earlier, or answer from what you already know and say it may be out of date",
        "fetch_url" to "ask the user to paste the text of the page",
        "browser_agent" to "say the page must be opened once the connection is back",
    )

    fun refusalFor(toolName: String, online: Boolean): String? {
        if (online || toolName !in NETWORK_TOOLS) return null
        val alternative = ALTERNATIVES[toolName] ?: "answer from the conversation or memory"
        return "No internet connection: $toolName needs internet, so it did not run. " +
            "Do not retry it now. Instead, $alternative. Tell the user this step needs a connection " +
            "and can be done once they are back online."
    }
}
