package com.airi.assistant.agent.subagent.impl

/** Validates citation ids emitted by a research synthesis without judging truth. */
object ResearchCitationVerifier {
    data class Result(
        val citedIds: Set<String>,
        val unknownIds: Set<String>,
        val status: Status,
    )

    enum class Status { VALID, MISSING, UNKNOWN }

    private val citationPattern = Regex("\\[(source-[0-9]+)]")

    fun verify(answer: String, availableIds: Set<String>): Result {
        val cited = citationPattern.findAll(answer).map { it.groupValues[1] }.toSet()
        val unknown = cited - availableIds
        val status = when {
            unknown.isNotEmpty() -> Status.UNKNOWN
            cited.isEmpty() -> Status.MISSING
            else -> Status.VALID
        }
        return Result(cited, unknown, status)
    }
}
