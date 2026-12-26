package com.airi.assistant.ui.generative

import com.airi.assistant.ui.text.ResponseComposition
import com.airi.assistant.ui.text.ResponseDeliveryState
import com.airi.assistant.ui.text.ResponseEvidence
import com.airi.assistant.ui.text.ResponseLane

/** The only layout modes GenUI may receive. Inline is deliberately the safe default. */
enum class GenerativeUiLayoutMode { INLINE, EXPANDED, WORKSPACE }

data class GenerativeUiCorrelation(
    val messageId: String,
    val executionId: String,
    val taskId: String,
    val runId: String,
) {
    init {
        require(messageId.isNotBlank() && executionId.isNotBlank() && taskId.isNotBlank() && runId.isNotBlank())
    }
}

data class GenerativeUiLayoutDecision(
    val mode: GenerativeUiLayoutMode,
    val reason: String,
    val accepted: Boolean,
) {
    companion object {
        fun fallback(reason: String): GenerativeUiLayoutDecision =
            GenerativeUiLayoutDecision(GenerativeUiLayoutMode.INLINE, reason, accepted = false)
    }
}

/**
 * Pure admission policy. It never infers a workspace from a component name or text.
 * Workspace requires completed evidence and a component explicitly capable of it.
 */
object GenerativeUiLayoutDecisionPolicy {
    fun decide(
        composition: ResponseComposition,
        evidence: ResponseEvidence,
        compiled: CompiledGenerativeUi,
        correlation: GenerativeUiCorrelation?,
    ): GenerativeUiLayoutDecision {
        if (correlation == null) return GenerativeUiLayoutDecision.fallback("missing-correlation")
        val specs = compiled.document.blocks.map { GenerativeUiComponentCatalog.find(it) }
        if (specs.any { it == null }) {
            return GenerativeUiLayoutDecision.fallback("component-not-supported-by-lane")
        }
        val knownSpecs = specs.filterNotNull()
        // A lane mismatch only withholds the richer layouts; the validated document
        // is still shown inline.
        if (knownSpecs.any { composition.lane !in it.supportedLanes }) {
            return GenerativeUiLayoutDecision(GenerativeUiLayoutMode.INLINE, "lane-mismatch-inline", true)
        }
        val can = { capability: GenerativeUiLayoutCapability ->
            knownSpecs.all { capability in it.layoutCapabilities }
        }
        val verifiedWorkspaceEvidence = evidence.artifacts.any {
            it.verified && it.state == ResponseDeliveryState.COMPLETED && it.runId == correlation.runId
        }
        if (composition.lane == ResponseLane.WORKSPACE && verifiedWorkspaceEvidence && can(GenerativeUiLayoutCapability.WORKSPACE)) {
            return GenerativeUiLayoutDecision(GenerativeUiLayoutMode.WORKSPACE, "verified-workspace-evidence", true)
        }
        val deepOrStructured = composition.density != com.airi.assistant.ui.text.ResponseDensity.COMPACT ||
            composition.lane in setOf(ResponseLane.DATA, ResponseLane.COMPARISON, ResponseLane.EXPLANATION)
        if (deepOrStructured && can(GenerativeUiLayoutCapability.EXPANDED)) {
            return GenerativeUiLayoutDecision(GenerativeUiLayoutMode.EXPANDED, "typed-density-and-component-capability", true)
        }
        return GenerativeUiLayoutDecision(GenerativeUiLayoutMode.INLINE, "safe-default-inline", true)
    }
}
