package com.airi.assistant.ui.generative

import com.airi.assistant.agent.loop.tool.RenderUiTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenUiPlacementTest {
    private val document =
        """{"version":1,"title":"T","blocks":[{"type":"stat","id":"a","value":"1"},{"type":"stat","id":"b","value":"2"}]}"""

    private fun accepted(text: String?) = RenderUiTool.render(document, text) as RenderUiTool.Result.Accepted

    private fun compiled(content: String) =
        (GenerativeUiCompiler.compileDetailed(content) as GenerativeUiCompileResult.Accepted).value

    @Test fun markersPutEachBlockBetweenItsParagraphs() {
        val result = accepted("First.\n\n[[ui:b]]\n\nSecond.\n\n[[ui:a]]\n\nLast.")
        val ui = compiled(result.content)
        assertEquals(2, result.blockCount)
        assertEquals(listOf("First.", "Second."), ui.surfaces.map { it.leadingText })
        assertEquals(listOf("b", "a"), ui.document.blocks.map { it.id })
        assertEquals("Last.", ui.trailingText)
        assertEquals("T", ui.surfaces.first().document.title)
        assertEquals(null, ui.surfaces.last().document.title)
    }

    @Test fun unplacedBlocksFollowTheText() {
        val ui = compiled(accepted("Intro\n[[ui:b]]\nOutro").content)
        assertEquals(listOf("b", "a"), ui.document.blocks.map { it.id })
        assertEquals("", ui.trailingText)
    }

    @Test fun textWithoutMarkersKeepsTheSingleSurface() {
        val ui = compiled(accepted("Intro").content)
        assertEquals(1, ui.surfaces.size)
        assertEquals("Intro", ui.leadingText)
    }

    @Test fun unknownOrRepeatedMarkerIsRejected() {
        assertTrue(RenderUiTool.render(document, "[[ui:zz]]") is RenderUiTool.Result.Rejected)
        assertTrue(RenderUiTool.render(document, "[[ui:a]]\n[[ui:a]]") is RenderUiTool.Result.Rejected)
    }

    @Test fun markerInsideCodeStaysCode() {
        val result = accepted("```\n[[ui:a]]\n```")
        assertTrue(result.content.startsWith("```\n[[ui:a]]\n```"))
        assertEquals(1, compiled(result.content).surfaces.size)
    }

    @Test fun localContractStaysShortAndAllowsSeveralBlocks() {
        assertTrue(GenerativeUiPromptContract.localText().length < 700)
        assertTrue(GenerativeUiPromptContract.localText().contains("at most 3"))
    }
}
