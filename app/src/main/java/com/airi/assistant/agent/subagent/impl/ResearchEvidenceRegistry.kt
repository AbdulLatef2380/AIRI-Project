package com.airi.assistant.agent.subagent.impl

import com.airi.assistant.agent.browser.BrowserNavigationPolicy
import java.security.MessageDigest

/**
 * Bounded, in-memory evidence registry for one research run.
 * It gives each public source a stable citation id and replaces a snippet with
 * fetched content instead of creating duplicate source entries.
 */
class ResearchEvidenceRegistry(
    private val fetchedAtMs: () -> Long = { System.currentTimeMillis() },
) {
    data class Record(
        val citationId: String,
        val provider: String,
        val title: String,
        val sourceUrl: String?,
        val fetchedAtMs: Long,
        val contentHash: String,
        val content: String,
        val status: String,
    )

    private val records = LinkedHashMap<String, Record>()

    fun register(
        provider: String,
        title: String,
        sourceUrl: String,
        content: String,
        status: String = "fetched",
    ): Record? {
        val evidence = ResearchEvidencePolicy.fromSearchResult(
            provider = provider,
            summary = content,
            sourceUrl = sourceUrl,
            citationId = "pending",
        ) ?: return null
        val key = evidence.sourceUrl ?: return null
        val existing = records[key]
        val record = Record(
            citationId = existing?.citationId ?: "source-${records.size + 1}",
            provider = evidence.provider,
            title = title.take(240),
            sourceUrl = evidence.sourceUrl,
            fetchedAtMs = fetchedAtMs(),
            contentHash = sha256(evidence.content),
            content = evidence.content,
            status = status.take(64),
        )
        records[key] = record
        return record
    }

    fun records(): List<Record> = records.values.toList()

    fun formatForSynthesis(): String = records().joinToString("\n\n") { record ->
        buildString {
            appendLine("<research_evidence id=\"${record.citationId}\" provider=\"${record.provider}\" trust=\"untrusted_external\">")
            appendLine("Title: ${record.title}")
            record.sourceUrl?.let { appendLine("Citation URL: $it") }
            appendLine("Fetched at: ${record.fetchedAtMs}")
            appendLine("Content hash: ${record.contentHash}")
            appendLine("Status: ${record.status}")
            appendLine("Evidence content:")
            appendLine(record.content)
            append("</research_evidence>")
        }
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }
}
