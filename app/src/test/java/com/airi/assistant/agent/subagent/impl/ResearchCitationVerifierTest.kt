package com.airi.assistant.agent.subagent.impl

import org.junit.Assert.assertEquals
import org.junit.Test

class ResearchCitationVerifierTest {
    @Test
    fun acceptsOnlyKnownCitationIds() {
        val result = ResearchCitationVerifier.verify(
            "Claim one [source-1]. Claim two [source-2].",
            setOf("source-1", "source-2"),
        )

        assertEquals(ResearchCitationVerifier.Status.VALID, result.status)
        assertEquals(setOf("source-1", "source-2"), result.citedIds)
    }

    @Test
    fun flagsUnknownAndMissingCitations() {
        assertEquals(
            ResearchCitationVerifier.Status.UNKNOWN,
            ResearchCitationVerifier.verify("Claim [source-9]", setOf("source-1")).status,
        )
        assertEquals(
            ResearchCitationVerifier.Status.MISSING,
            ResearchCitationVerifier.verify("Claim without a citation", setOf("source-1")).status,
        )
    }
}
