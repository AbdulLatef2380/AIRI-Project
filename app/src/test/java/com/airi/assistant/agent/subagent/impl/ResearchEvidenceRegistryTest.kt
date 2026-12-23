package com.airi.assistant.agent.subagent.impl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchEvidenceRegistryTest {
    @Test
    fun duplicateUrlKeepsCitationIdAndUpdatesContent() {
        val registry = ResearchEvidenceRegistry { 1234L }

        val first = registry.register("brave", "A", "https://example.com/a", "snippet")
        val second = registry.register("jina", "A full page", "https://example.com/a", "full page")

        assertNotNull(first)
        assertNotNull(second)
        assertEquals(first!!.citationId, second!!.citationId)
        assertEquals(1, registry.records().size)
        assertEquals("full page", registry.records().single().content)
        assertTrue(registry.records().single().contentHash.isNotBlank())
    }

    @Test
    fun privateUrlIsNotRegistered() {
        val registry = ResearchEvidenceRegistry { 1234L }

        assertNull(registry.register("brave", "Private", "http://127.0.0.1/admin", "secret"))
        assertTrue(registry.records().isEmpty())
    }
}
