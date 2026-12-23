package com.airi.assistant.agent.subagent.impl

import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchReportBuilderTest {
    @Test
    fun reportIsBoundedAndIncludesIntegrityAndEvidence() {
        val report = ResearchReportBuilder.build(
            query = "query",
            answer = "answer",
            evidenceIds = listOf("source-1"),
            citationIntegrity = "valid",
            evidenceBlock = "evidence",
        )

        assertTrue(report.length <= ResearchReportBuilder.MAX_REPORT_CHARS)
        assertTrue(report.contains("Citation integrity"))
        assertTrue(report.contains("source-1"))
        assertTrue(report.contains("evidence"))
    }
}
