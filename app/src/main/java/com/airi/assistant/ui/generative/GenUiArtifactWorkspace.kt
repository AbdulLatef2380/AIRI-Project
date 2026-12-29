package com.airi.assistant.ui.generative

import com.airi.assistant.workspace.ArtifactManager
import org.json.JSONArray
import org.json.JSONObject

/** Data returned only after ArtifactManager verifies project ownership, file location, size and hash. */
sealed interface GenUiArtifactWorkspaceResult {
    data class Diff(val beforeName: String, val afterName: String, val rows: List<DiffRow>) : GenUiArtifactWorkspaceResult
    data class Data(val name: String, val headers: List<String>, val rows: List<List<String>>) : GenUiArtifactWorkspaceResult
    data object Unavailable : GenUiArtifactWorkspaceResult
}

data class DiffRow(val marker: String, val text: String)

data class GenUiArtifactReference(val artifactId: String, val projectId: String, val contentHash: String) {
    init { require(artifactId.isNotBlank() && projectId.isNotBlank() && contentHash.matches(Regex("[a-fA-F0-9]{64}"))) }
}

object GenUiArtifactWorkspace {
    const val MAX_ROWS = 200
    const val MAX_COLUMNS = 12
    const val MAX_CELL_CHARS = 500
    private const val MAX_DIFF_LINES = 300

    suspend fun diff(
        manager: ArtifactManager,
        projectId: String,
        beforeId: String,
        afterId: String,
    ): GenUiArtifactWorkspaceResult {
        val before = manager.readVerifiedTextForProject(beforeId, projectId) ?: return GenUiArtifactWorkspaceResult.Unavailable
        val after = manager.readVerifiedTextForProject(afterId, projectId) ?: return GenUiArtifactWorkspaceResult.Unavailable
        if (!validProvenance(before.artifact) || !validProvenance(after.artifact)) return GenUiArtifactWorkspaceResult.Unavailable
        val left = before.text.lines().take(MAX_DIFF_LINES)
        val right = after.text.lines().take(MAX_DIFF_LINES)
        return GenUiArtifactWorkspaceResult.Diff(
            before.artifact.name,
            after.artifact.name,
            compareLines(left, right).take(MAX_DIFF_LINES * 2),
        )
    }

    suspend fun data(
        manager: ArtifactManager,
        projectId: String,
        artifactId: String,
        format: String,
    ): GenUiArtifactWorkspaceResult {
        val loaded = manager.readVerifiedTextForProject(artifactId, projectId) ?: return GenUiArtifactWorkspaceResult.Unavailable
        if (!validProvenance(loaded.artifact)) return GenUiArtifactWorkspaceResult.Unavailable
        val actualExtension = loaded.artifact.physicalExtension.ifBlank { loaded.artifact.name.substringAfterLast('.', "") }
            .lowercase()
        if (actualExtension != format || loaded.artifact.mimeType.lowercase().let { mime ->
                when (format) {
                    "csv" -> mime !in setOf("text/csv", "application/csv", "text/plain")
                    "tsv" -> mime !in setOf("text/tab-separated-values", "text/plain")
                    "json" -> mime !in setOf("application/json", "text/json", "text/plain")
                    else -> true
                }
            }) return GenUiArtifactWorkspaceResult.Unavailable
        val table = when (format) {
            "csv" -> parseDelimited(loaded.text, ',')
            "tsv" -> parseDelimited(loaded.text, '\t')
            "json" -> parseJsonTable(loaded.text)
            else -> null
        } ?: return GenUiArtifactWorkspaceResult.Unavailable
        if (table.first.isEmpty() || table.first.size > MAX_COLUMNS || table.second.size > MAX_ROWS ||
            table.second.any { it.size != table.first.size }
        ) return GenUiArtifactWorkspaceResult.Unavailable
        return GenUiArtifactWorkspaceResult.Data(
            loaded.artifact.name,
            table.first.map { it.take(MAX_CELL_CHARS) },
            table.second.map { row -> row.map { it.take(MAX_CELL_CHARS) } },
        )
    }

    private fun validProvenance(artifact: ArtifactManager.Artifact): Boolean =
        artifact.projectId.isNotBlank() && (artifact.taskId == null ||
            (!artifact.runId.isNullOrBlank() && !artifact.stepId.isNullOrBlank()))

    private fun parseDelimited(text: String, delimiter: Char): Pair<List<String>, List<List<String>>>? {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                char == '"' && quoted && text.getOrNull(index + 1) == '"' -> { cell.append('"'); index++ }
                char == '"' -> quoted = !quoted
                char == delimiter && !quoted -> { row += cell.toString(); cell.setLength(0) }
                (char == '\n' || char == '\r') && !quoted -> {
                    row += cell.toString(); cell.setLength(0)
                    if (row.any(String::isNotEmpty)) rows += row
                    row = mutableListOf()
                    if (char == '\r' && text.getOrNull(index + 1) == '\n') index++
                    if (rows.size > MAX_ROWS + 1) return null
                }
                else -> if (cell.length < MAX_CELL_CHARS + 1) cell.append(char) else return null
            }
            index++
        }
        if (quoted) return null
        row += cell.toString()
        if (row.any(String::isNotEmpty)) rows += row
        val headers = rows.firstOrNull() ?: return null
        if (headers.isEmpty() || headers.size > MAX_COLUMNS) return null
        val data = rows.drop(1)
        if (data.any { it.size != headers.size }) return null
        return headers to data
    }

    private fun parseJsonTable(text: String): Pair<List<String>, List<List<String>>>? = runCatching {
        val array = JSONArray(text)
        if (array.length() !in 1..MAX_ROWS) return null
        val first = array.opt(0)
        when (first) {
            is JSONObject -> {
                val headers = first.keys().asSequence().toList()
                if (headers.isEmpty() || headers.size > MAX_COLUMNS) return null
                val rows = (0 until array.length()).map { index ->
                    val item = array.optJSONObject(index) ?: return null
                    headers.map { item.opt(it)?.toString().orEmpty() }
                }
                headers to rows
            }
            is JSONArray -> {
                val headersJson = first
                if (headersJson.length() !in 1..MAX_COLUMNS) return null
                val headers = (0 until headersJson.length()).map { headersJson.optString(it) }
                val rows = (1 until array.length()).map { index ->
                    val item = array.optJSONArray(index) ?: return null
                    if (item.length() != headers.size) return null
                    (0 until item.length()).map { item.opt(it)?.toString().orEmpty() }
                }
                headers to rows
            }
            else -> null
        }
    }.getOrNull()

    /** Bounded LCS diff. Output is inert text with explicit add/remove markers. */
    private fun compareLines(before: List<String>, after: List<String>): List<DiffRow> {
        val n = before.size
        val m = after.size
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            lcs[i][j] = if (before[i] == after[j]) lcs[i + 1][j + 1] + 1
            else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
        val result = mutableListOf<DiffRow>()
        var i = 0
        var j = 0
        while (i < n || j < m) {
            when {
                i < n && j < m && before[i] == after[j] -> { result += DiffRow(" ", before[i]); i++; j++ }
                i < n && (j >= m || lcs[i + 1][j] >= lcs[i][j + 1]) -> { result += DiffRow("−", before[i]); i++ }
                else -> { result += DiffRow("+", after[j]); j++ }
            }
        }
        return result
    }
}
