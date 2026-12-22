package com.airi.assistant.ui.generative

import com.airi.assistant.agent.loop.GenerativeUiRepairPolicy
import com.airi.assistant.agent.loop.tool.RenderUiTool
import com.airi.assistant.agent.loop.tool.BuiltinTools
import com.airi.assistant.product.GenerativeUiIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for the GenUI pipeline gaps found while tracing render_ui end to end. */
class GenUiPipelineFixesTest {
    private val stat = """{"version":1,"blocks":[{"type":"stat","id":"total","value":"7"}]}"""

    @Test fun renderUiToolDescribesTheSchemaToTheModel() {
        val description = BuiltinTools.RENDER_UI.parameters.getValue("document").description
        listOf("stat", "bar_chart", "table", "form", "actions", "checklist", "diagram").forEach {
            assertTrue("schema must name $it", description.contains(it))
        }
        assertTrue(description.contains("unique"))
    }

    @Test fun rejectedRenderUiNamesTheProblem() {
        val bad = """{"version":1,"blocks":[{"type":"table","id":"t","headers":["a","b"],"rows":[["1"]]}]}"""
        val result = RenderUiTool.render(bad) as RenderUiTool.Result.Rejected
        assertTrue(result.reason, result.reason.contains("invalid_schema"))
        assertTrue(result.reason, result.reason.contains("call render_ui once more"))
    }

    @Test fun compilerExposesBoundedDetailForRejections() {
        val bad = "```airi-ui\n{\"version\":1,\"blocks\":[{\"type\":\"nope\",\"id\":\"x\"}]}\n```"
        val rejected = GenerativeUiCompiler.compileDetailed(bad) as GenerativeUiCompileResult.Rejected
        assertEquals(GenerativeUiRejectReason.UNKNOWN_BLOCK, rejected.reason)
        assertTrue((rejected.detail?.length ?: 0) <= 200)
    }

    @Test fun truncatedStructuredOutputDoesNotThrowAndIsRepairable() {
        val truncated = """{"version":1,"blocks":[{"type":"stat","id":"total","val"""
        val result = GenerativeUiNormalization.normalize(truncated)
        assertTrue(result is GenerativeUiNormalization.Result.Rejected)
        assertEquals(GenerativeUiRejectReason.BAD_JSON, (result as GenerativeUiNormalization.Result.Rejected).reason)
        assertEquals(
            GenerativeUiRejectReason.BAD_JSON,
            GenerativeUiRepairPolicy.reasonToRepair(truncated, "openai", toolsInvoked = 0),
        )
    }

    @Test fun plainJsonThatIsNotADocumentStaysPlainText() {
        assertNull(GenerativeUiRepairPolicy.reasonToRepair("""{"city":"Khartoum"}""", "openai", 0))
        assertTrue(GenerativeUiNormalization.normalize("""{"broken": """) is GenerativeUiNormalization.Result.Rejected)
    }

    @Test fun repairedRawJsonIsAcceptedAsCanonicalFence() {
        val accepted = GenerativeUiRepairPolicy.acceptRepaired(stat)
        assertNotNull(accepted)
        assertTrue(accepted!!.startsWith("```airi-ui"))
    }

    @Test fun backticksInsideAJsonStringDoNotCloseTheFence() {
        val doc = """{"version":1,"blocks":[{"type":"table","id":"t","headers":["cmd","use"],"rows":[["```ls```","list"]]}]}"""
        val compiled = GenerativeUiCompiler.compile("intro\n```airi-ui\n$doc\n```\nafter")
        assertNotNull(compiled)
        assertTrue(compiled!!.surroundingText.contains("intro"))
        assertTrue(compiled.surroundingText.contains("after"))
    }

    @Test fun onlyInFlightOrFinishedActionsLockAControl() {
        val phases = GenerativeUiStateStore.ActionPhase.values().associateWith { it.locksControl }
        assertFalse(phases.getValue(GenerativeUiStateStore.ActionPhase.STAGED))
        assertFalse(phases.getValue(GenerativeUiStateStore.ActionPhase.FAILED))
        assertTrue(phases.getValue(GenerativeUiStateStore.ActionPhase.RUNNING))
        assertTrue(phases.getValue(GenerativeUiStateStore.ActionPhase.SUCCEEDED))
    }

    @Test fun intentNoLongerFiresOnGenericWords() {
        assertFalse(GenerativeUiIntent.suggestsStructuredOutput("ما هو حسابي على الموقع"))
        assertFalse(GenerativeUiIntent.suggestsStructuredOutput("help me plan my day"))
        assertFalse(GenerativeUiIntent.suggestsStructuredOutput("give me the steps to reset the router"))
        assertTrue(GenerativeUiIntent.suggestsStructuredOutput("compare sales by region in a table"))
        assertTrue(GenerativeUiIntent.suggestsStructuredOutput("قارن بين الخيارين"))
    }

    @Test fun actionMessagesAreRecognisedAndDoNotRequestNewUi() {
        val action = "[AIRI_UI_ACTION:apply] period=Week"
        assertTrue(GenerativeUiPromptContract.isActionMessage(action))
        assertTrue(GenerativeUiPromptContract.isActionMessage(action.lowercase()))
        assertFalse(GenerativeUiIntent.suggestsStructuredOutput(action + " chart"))
        assertTrue(GenerativeUiPromptContract.fullText().contains("AIRI_UI_ACTION"))
    }
}
