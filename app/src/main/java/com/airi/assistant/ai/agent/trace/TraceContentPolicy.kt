package com.airi.assistant.ai.agent.trace

/**
 * Single field-level policy for tool parameters that are persisted in an agent trace.
 *
 * Earlier the mapper and the manager blanked EVERY parameter to "[OMITTED]", which made the stored trace
 * useless for diagnosis (no limit, mode, timeout… for any tool). Free text (queries, paths, file names,
 * bodies, ids of user data) still never reaches storage; only an allow-list of well-known, non-identifying
 * control keys is kept, and only when the value itself is a short token (no spaces, no path separators, no
 * URLs). Everything else stays "[OMITTED]".
 */
object TraceContentPolicy {
    const val OMITTED = "[OMITTED]"

    private val SAFE_KEYS = setOf(
        "limit", "count", "max_results", "offset", "page", "timeout", "timeout_ms", "mode", "format",
        "type", "kind", "language", "lang", "method", "level", "sort", "order", "recursive", "dry_run",
        "encoding", "action", "operation", "depth", "lines", "line_count", "size", "length", "attempt",
        "index", "priority", "stage", "status",
    )

    private val SAFE_VALUE = Regex("[A-Za-z0-9_.:-]{1,40}")

    /** Safe copy of [params]: allow-listed control keys keep a short token value, everything else is omitted. */
    fun redactParams(params: Map<String, String>): Map<String, String> =
        params.mapValues { (key, value) ->
            val trimmed = value.trim()
            if (key.trim().lowercase() in SAFE_KEYS && SAFE_VALUE.matches(trimmed) && !trimmed.contains("..")) {
                trimmed
            } else OMITTED
        }
}
