package com.airi.assistant.ui.generative

import com.airi.assistant.ui.text.ConversationResponseCompositionPlanner
import com.airi.assistant.ui.text.ResponseComposition
import com.airi.assistant.ui.text.ResponseDensity
import com.airi.assistant.ui.text.ResponseEvidence
import com.airi.assistant.ui.text.ResponseLane
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerativeUiLayoutDecisionTest {
    private val correlation = GenerativeUiCorrelation("42", "exec-1", "task-1", "run-1")
    private fun compiled(type: String = "stat"): CompiledGenerativeUi {
        val payload = when (type) {
            "cards" -> "{\"type\":\"cards\",\"id\":\"x\",\"items\":[{\"id\":\"i\",\"title\":\"T\",\"body\":\"B\"}]}"
            "bar_chart" -> "{\"type\":\"bar_chart\",\"id\":\"x\",\"labels\":[\"A\"],\"values\":[1]}"
            else -> "{\"type\":\"$type\",\"id\":\"x\",\"value\":\"1\"}"
        }
        return requireNotNull(GenerativeUiCompiler.compile(
        "```airi-ui\n{\"version\":1,\"blocks\":[$payload]}\n```",
    ))
    }
    private fun composition(lane: ResponseLane, density: ResponseDensity = ResponseDensity.COMPACT) = ResponseComposition(
        lane, density, emptyList(), false, false, false, false, true, false,
    )

    @Test fun shortConversationStaysInline() {
        val result = GenerativeUiLayoutDecisionPolicy.decide(composition(ResponseLane.CONVERSATION), ResponseEvidence(), compiled(), correlation)
        assertEquals(GenerativeUiLayoutMode.INLINE, result.mode)
        assertTrue(result.accepted)
    }

    @Test fun expandedNeedsTypedDensityOrStructuredLane() {
        val result = GenerativeUiLayoutDecisionPolicy.decide(composition(ResponseLane.CONVERSATION), ResponseEvidence(), compiled(), correlation)
        assertEquals(GenerativeUiLayoutMode.INLINE, result.mode)
        val expanded = GenerativeUiLayoutDecisionPolicy.decide(composition(ResponseLane.DATA), ResponseEvidence(), compiled("bar_chart"), correlation)
        assertEquals(GenerativeUiLayoutMode.EXPANDED, expanded.mode)
    }

    @Test fun workspaceNeedsVerifiedEvidenceAndSuitableComponent() {
        val noEvidence = GenerativeUiLayoutDecisionPolicy.decide(composition(ResponseLane.WORKSPACE), ResponseEvidence(), compiled("cards"), correlation)
        assertEquals(GenerativeUiLayoutMode.INLINE, noEvidence.mode)
        val verified = GenerativeUiLayoutDecisionPolicy.decide(
            composition(ResponseLane.WORKSPACE),
            ResponseEvidence(
                artifacts = listOf(
                    com.airi.assistant.ui.text.ResponseArtifactEvidence("artifact-1", "project-1", "run-1", verified = true),
                ),
            ),
            compiled("cards"), correlation,
        )
        assertEquals(GenerativeUiLayoutMode.WORKSPACE, verified.mode)
    }

    @Test fun mismatchedComponentOrCorrelationFallsBack() {
        val wrongComponent = GenerativeUiLayoutDecisionPolicy.decide(composition(ResponseLane.DATA), ResponseEvidence(), compiled("cards"), correlation)
        assertTrue(wrongComponent.accepted)
        assertEquals(GenerativeUiLayoutMode.INLINE, wrongComponent.mode)
        val missingCorrelation = GenerativeUiLayoutDecisionPolicy.decide(composition(ResponseLane.DATA), ResponseEvidence(), compiled(), null)
        assertFalse(missingCorrelation.accepted)
    }
}
