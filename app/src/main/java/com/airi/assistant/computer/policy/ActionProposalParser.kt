package com.airi.assistant.computer.policy

import com.airi.assistant.agent.browser.BrowserNavigationPolicy
import com.airi.assistant.computer.contracts.ComputerActionProposal
import com.google.gson.JsonParser

/** Strict parser and validator for model replies and user edits. Anything unexpected is null. */
object ActionProposalParser {
    private const val MAX_REASON = 300
    private const val MAX_TEXT = 500
    private const val MAX_BODY = 4_000
    private val RECIPIENT = Regex("^[+0-9][0-9 ()-]{2,31}$")

    fun parse(reply: String, knownElementIds: Set<Int>): ComputerActionProposal? = runCatching {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val json = JsonParser.parseString(reply.substring(start, end + 1)).asJsonObject
        fun string(name: String): String =
            json.get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()

        val reason = string("reason").take(MAX_REASON)
        val proposal = when (string("action")) {
            "open_app" -> ComputerActionProposal.OpenApp(string("app"), reason)
            "open_url" -> ComputerActionProposal.OpenUrl(string("url"), reason)
            "prepare_message" ->
                ComputerActionProposal.PrepareMessage(string("recipient"), string("body"), reason)
            "user_step" -> ComputerActionProposal.UserStep(
                instruction = string("instruction"),
                elementId = json.get("element")?.takeIf { it.isJsonPrimitive }
                    ?.let { runCatching { it.asInt }.getOrNull() }
                    ?.takeIf { it in knownElementIds },
                reason = reason,
            )
            "done" -> ComputerActionProposal.Done(string("summary").take(MAX_TEXT), reason)
            else -> return null
        }
        validate(proposal)
    }.getOrNull()

    /** Returns the normalised proposal, or null when it is not acceptable. */
    fun validate(proposal: ComputerActionProposal): ComputerActionProposal? = when (proposal) {
        is ComputerActionProposal.OpenApp ->
            proposal.takeIf { it.appName.isNotBlank() && it.appName.length <= 128 }
        is ComputerActionProposal.OpenUrl ->
            BrowserNavigationPolicy.normalizePublicHttpUrl(proposal.url)
                ?.let { proposal.copy(url = it) }
        is ComputerActionProposal.PrepareMessage -> proposal.takeIf {
            RECIPIENT.matches(it.recipient) && it.body.isNotBlank() && it.body.length <= MAX_BODY
        }
        is ComputerActionProposal.UserStep ->
            proposal.takeIf { it.instruction.isNotBlank() && it.instruction.length <= MAX_TEXT }
        is ComputerActionProposal.Done -> proposal
    }
}
