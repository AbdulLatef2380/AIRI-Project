package com.airi.assistant.ui.generative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class GenUiMultiSurfaceTest {
    private fun fence(block: String) = "```airi-ui\n{\"version\":1,\"blocks\":[$block]}\n```"
    private val stat = """{"type":"stat","id":"s","value":"1"}"""
    private val actions = """{"type":"actions","id":"a","options":[{"id":"go","label":"Go","prompt":"more"}]}"""

    @Test
    fun surfacesKeepTheirPlaceInTheProse() {
        val compiled = GenerativeUiCompiler.compile("one\n${fence(stat)}\ntwo\n${fence(actions)}\nthree")!!
        assertEquals(listOf("one", "two"), compiled.surfaces.map { it.leadingText })
        assertEquals("three", compiled.trailingText)
        assertEquals(2, compiled.document.blocks.size)
    }

    @Test
    fun duplicateIdsAcrossFencesStayRoutable() {
        val text = fence(actions) + "\n" + fence(actions)
        val compiled = GenerativeUiCompiler.compile(text)!!
        assertEquals(listOf("a", "a_2"), compiled.document.blocks.map { it.id })
        assertNotNull(GenerativeUiCompiler.rebuildAction(text, GenerativeUiAction(id = "go")))
        assertNotNull(GenerativeUiCompiler.rebuildAction(text, GenerativeUiAction(id = "go_2")))
    }

    @Test
    fun anInvalidFenceDoesNotHideTheValidOne() {
        val compiled = GenerativeUiCompiler.compile(fence("""{"type":"nope","id":"x"}""") + "\n" + fence(stat))!!
        assertEquals(1, compiled.surfaces.size)
    }

    @Test
    fun everyNearMissFenceIsRepaired() {
        val loose = "```airi-ui\n{\"blocks\":[{\"type\":\"stat\",\"value\":\"1\"}]}\n```"
        val repaired = GenerativeUiAnswerRepair.normalize("$loose\nmiddle\n$loose")
        assertEquals(2, GenerativeUiCompiler.compile(repaired)!!.surfaces.size)
    }
}
