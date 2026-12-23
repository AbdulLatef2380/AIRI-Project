package com.airi.assistant.ui.run

import com.airi.assistant.ui.generative.CompiledGenerativeUi
import com.airi.assistant.ui.generative.GenerativeUiBlock
import com.airi.assistant.ui.generative.GenerativeUiCompiler

/** The stored answer split into readable text and, when it survived storage intact, its surface. */
data class RunAnswer(
    val prose: String,
    val ui: CompiledGenerativeUi?,
    /** The answer had an interactive surface that the bounded trace copy cannot rebuild. */
    val uiOnlyInChat: Boolean,
)

/**
 * The trace keeps a short, redacted copy of the answer, so a surface is often cut mid-way. The raw
 * `airi-ui` JSON is never shown. A rebuilt surface is display-only here: blocks that can stage an
 * action belong to the chat message, which owns the source checks for actions.
 */
fun runAnswer(finalResult: String): RunAnswer {
    val prose = GenerativeUiCompiler.withoutGenerativeUi(finalResult).trim()
    if (prose == finalResult.trim()) return RunAnswer(prose, null, false)
    val compiled = GenerativeUiCompiler.compile(finalResult)
    val displayOnly = compiled?.takeIf { it.document.blocks.none(::isInteractive) }
    return RunAnswer(prose, displayOnly, uiOnlyInChat = displayOnly == null)
}

private fun isInteractive(block: GenerativeUiBlock): Boolean = when (block) {
    is GenerativeUiBlock.Actions,
    is GenerativeUiBlock.Form,
    is GenerativeUiBlock.Approval,
    is GenerativeUiBlock.Rating,
    -> true
    is GenerativeUiBlock.Cards -> block.items.any { it.actionId != null }
    else -> false
}
