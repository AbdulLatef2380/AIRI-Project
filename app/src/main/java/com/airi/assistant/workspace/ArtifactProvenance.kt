package com.airi.assistant.workspace

/**
 * Bounded execution metadata for a generated artifact.
 *
 * The artifact file remains private app storage. This record is intentionally
 * metadata-only: it links the result to its owning project and optional durable
 * task/run/step without copying prompts, tool arguments, secret values, raw
 * paths, provider responses, or model payloads into Room.
 */
data class ArtifactProvenance(
    val projectId: String,
    val ownerUserId: String = "anonymous",
    val taskId: String? = null,
    val runId: String? = null,
    val taskRunId: String? = runId,
    val stepId: String? = null,
    val sourceExecutionId: String? = null,
    val toolId: String? = null,
    val modelId: String? = null,
    val summary: String = "",
    val retentionPolicy: String = DEFAULT_RETENTION_POLICY,
    val redactionStatus: String = REDACTION_APPLIED,
    val storageLocation: String = PRIVATE_APP_STORAGE,
) {
    fun isWellFormed(): Boolean {
        if (projectId.isBlank() || projectId.length > MAX_ID_CHARS || ownerUserId.isBlank()) return false
        if (!allBounded(ownerUserId, taskId, runId, taskRunId, stepId, sourceExecutionId, toolId, modelId)) return false
        if (summary.length > MAX_SUMMARY_CHARS || looksSensitive(summary)) return false
        if (retentionPolicy !in RETENTION_POLICIES || redactionStatus !in REDACTION_STATUSES || storageLocation != PRIVATE_APP_STORAGE) return false
        val hasTask = !taskId.isNullOrBlank()
        if (hasTask != (!taskRunId.isNullOrBlank() && !stepId.isNullOrBlank())) return false
        return true
    }

    fun isOwnedBy(
        projectId: String,
        taskId: String? = null,
        runId: String? = null,
        stepId: String? = null,
    ): Boolean = isWellFormed() && this.projectId == projectId &&
        this.taskId == taskId && this.runId == runId && this.stepId == stepId

    private fun allBounded(vararg values: String?): Boolean = values.all { value ->
        value == null || (value.isNotBlank() && value.length <= MAX_ID_CHARS)
    }

    private fun looksSensitive(value: String): Boolean = SENSITIVE_VALUE.containsMatchIn(value)

    companion object {
        const val MAX_ID_CHARS = 160
        const val MAX_SUMMARY_CHARS = 480
        const val DEFAULT_RETENTION_POLICY = "session"
        const val PRIVATE_APP_STORAGE = "private_app_files"
        const val REDACTION_APPLIED = "applied"
        val RETENTION_POLICIES = setOf("session", "task", "account")
        val REDACTION_STATUSES = setOf("applied", "not_applicable", "uninspected_binary")
        val SENSITIVE_VALUE = Regex(
            "(?i)(api[_ -]?key|authorization|bearer\\s+[a-z0-9._-]{8,}|password|secret|token\\s*[:=])"
        )
    }
}
