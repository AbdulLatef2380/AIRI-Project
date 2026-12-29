package com.airi.assistant.assistant

/**
 * What the bar remembers between follow-up questions. It keeps questions and answers only, never
 * the screen text, lives in memory and is cleared when the bar closes.
 */
internal class AssistantConversation(
    private val maxExchanges: Int = 4,
    private val maxCharsPerTurn: Int = 1_500,
) {
    data class Turn(val role: String, val content: String)

    private val turns = ArrayDeque<Turn>()

    fun history(): List<Turn> = turns.toList()

    fun remember(question: String, answer: String) {
        if (question.isBlank() || answer.isBlank()) return
        turns.addLast(Turn("user", question.take(maxCharsPerTurn)))
        turns.addLast(Turn("assistant", answer.take(maxCharsPerTurn)))
        while (turns.size > maxExchanges * 2) turns.removeFirst()
    }

    fun clear() = turns.clear()

    /** Local inference takes a single text, so earlier turns go in front of the request. */
    fun localPrompt(current: String): String {
        if (turns.isEmpty()) return ""
        val earlier = turns.joinToString("\n") { "${it.role}: ${it.content}" }
        return "<earlier_conversation>\n$earlier\n</earlier_conversation>\n\n$current"
    }
}

/** Knows when a spoken reply is over: the text has ended and every queued sentence was played. */
internal class SpokenReply {
    private val pending = mutableSetOf<String>()
    private var textEnded = false
    private var reported = false

    fun start() {
        pending.clear()
        textEnded = false
        reported = false
    }

    fun queued(id: String) { pending.add(id) }

    /** True once, when this was the last thing left to play. */
    fun played(id: String): Boolean = pending.remove(id) && finished()

    /** True once, when nothing is left to play at the time the text ends. */
    fun textEnded(): Boolean {
        textEnded = true
        return finished()
    }

    private fun finished(): Boolean {
        if (reported || !textEnded || pending.isNotEmpty()) return false
        reported = true
        return true
    }
}
