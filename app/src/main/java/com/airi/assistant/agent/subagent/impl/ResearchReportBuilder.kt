package com.airi.assistant.agent.subagent.impl

object ResearchReportBuilder {
    const val MAX_REPORT_CHARS = 100_000

    fun build(
        query: String,
        answer: String,
        evidenceIds: List<String>,
        citationIntegrity: String,
        evidenceBlock: String,
    ): String = buildString {
        appendLine("# Research Report")
        appendLine()
        appendLine("## Query")
        appendLine(query.take(2_000))
        appendLine()
        appendLine("## Citation integrity")
        appendLine(citationIntegrity)
        appendLine("Evidence IDs: ${evidenceIds.joinToString(", ").take(2_000)}")
        appendLine()
        appendLine("## Answer")
        appendLine(answer.take(20_000))
        appendLine()
        appendLine("## Evidence")
        appendLine(evidenceBlock.take(70_000))
    }.take(MAX_REPORT_CHARS)
}
