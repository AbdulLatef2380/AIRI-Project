package com.airi.assistant.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class TemplateBlanksTest {
    @Test
    fun gapsAreNamedOnceAndFilledInOrder() {
        val text = "Plan [name] in [city] for [name]"
        assertEquals(listOf("name", "city"), TemplateBlanks.names(text))
        assertEquals("Plan AIRI in [city] for AIRI", TemplateBlanks.fill(text, listOf("AIRI", " ")))
        assertEquals("Plan a b in Juba for a b", TemplateBlanks.fill(text, listOf("a\n[b]", "Juba")))
    }
}
