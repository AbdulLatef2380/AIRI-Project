package com.airi.assistant.execution.network

/**
 * What the model and the remote-control channel are told about the connection.
 *
 * Pure Kotlin with no Android types, so the wording and the gating rule are unit-testable on the
 * JVM. Callers read the connection state themselves (ConnectivityMonitor) and pass it in.
 */
object ConnectionPolicy {

    /**
     * One line added to every turn's system prompt. It lets the model plan around the connection
     * before a tool fails, instead of learning about the outage only from a refusal.
     */
    fun promptLine(online: Boolean): String {
        val tools = OfflineToolPolicy.NETWORK_TOOLS.sorted().joinToString(", ")
        return if (online) {
            "CONNECTION: online. Internet tools ($tools) can run when they are available to you."
        } else {
            "CONNECTION: offline. Internet tools ($tools) cannot run now. Answer from the conversation " +
                "and memory when you can. If a step needs internet, say so plainly and offer to continue " +
                "once the connection is back. Never invent live results."
        }
    }

    /**
     * Refusal for remote AIRI-computer actions, or null when they may be sent. Firestore accepts
     * writes while offline and queues them locally, so without this check a command could sit
     * unsent while the caller waits as if it had succeeded.
     */
    fun remoteComputerRefusal(online: Boolean): String? =
        if (online) {
            null
        } else {
            "No internet connection: the AIRI computer cannot be reached right now. " +
                "Connect to the internet and try again."
        }

    /**
     * Refusal for a local browser page that must be fetched from the internet (open or search),
     * or null when the page can load. Offline, the page would fail only after the WebView
     * reports errors, so the caller is told up front and can answer another way.
     */
    fun webPageRefusal(online: Boolean): String? =
        if (online) {
            null
        } else {
            "No internet connection: the AIRI browser cannot load a web page now. Do not retry. " +
                "Answer from what you already know and say it may be out of date, or tell the user " +
                "the page needs a connection."
        }
}
