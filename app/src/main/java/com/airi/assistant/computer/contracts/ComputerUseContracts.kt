package com.airi.assistant.computer.contracts

/** One line of text recognised on screen, in captured-frame pixels. */
data class ScreenElement(
    val id: Int,
    val text: String,
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0,
) {
    val hasBounds: Boolean get() = right > left && bottom > top
}

/** A sanitised view of one captured frame. It never carries pixels and is never persisted. */
data class ComputerObservation(
    val id: String,
    val capturedAtMs: Long,
    val width: Int,
    val height: Int,
    val elements: List<ScreenElement>,
    val redactedCount: Int = 0,
)

/**
 * What the model may suggest. There is deliberately no tap, swipe or type proposal: AIRI never
 * drives another app's UI. Every variant is either a native user handoff or an instruction the
 * person carries out themselves.
 */
sealed interface ComputerActionProposal {
    val reason: String

    data class OpenApp(val appName: String, override val reason: String) : ComputerActionProposal
    data class OpenUrl(val url: String, override val reason: String) : ComputerActionProposal
    data class PrepareMessage(
        val recipient: String,
        val body: String,
        override val reason: String,
    ) : ComputerActionProposal

    /** Guidance only; [elementId] points at the element to highlight in the preview. */
    data class UserStep(
        val instruction: String,
        val elementId: Int?,
        override val reason: String,
    ) : ComputerActionProposal

    data class Done(val summary: String, override val reason: String = "") : ComputerActionProposal
}

enum class ComputerSessionPhase { IDLE, CAPTURING, OBSERVED, PLANNING, AWAITING_DECISION, EXECUTING, FINISHED }
