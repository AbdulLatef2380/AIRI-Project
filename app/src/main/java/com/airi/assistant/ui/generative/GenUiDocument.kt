package com.airi.assistant.ui.generative

import org.json.JSONArray
import org.json.JSONObject

/**
 * Durable, replayable GenUI envelope. The component tree is inert JSON from the
 * closed component catalog; it is never Kotlin, JavaScript, HTML, or a command.
 */
data class GenUiDocument(
    val documentId: String,
    val schemaVersion: Int,
    val rendererVersion: String,
    val taskId: String,
    val taskRunId: String,
    val messageId: Long,
    val componentTree: String,
    val dataReferences: List<GenUiDataReference> = emptyList(),
    val actionDefinitions: List<GenUiActionDefinition> = emptyList(),
    val artifactReferences: List<GenUiArtifactReference> = emptyList(),
    val validationStatus: GenUiValidationStatus = GenUiValidationStatus.UNVALIDATED,
    val createdAt: Long,
) {
    init {
        require(documentId.matches(ID_PATTERN))
        require(schemaVersion > 0)
        require(rendererVersion.isNotBlank() && rendererVersion.length <= 80)
        require(taskId.isNotBlank() && taskRunId.isNotBlank() && messageId > 0)
        require(componentTree.length in 2..MAX_COMPONENT_TREE_CHARS)
        require(dataReferences.size <= MAX_REFERENCES)
        require(actionDefinitions.size <= MAX_ACTIONS)
        require(artifactReferences.size <= MAX_REFERENCES)
    }

    /** Re-enters the existing strict compiler; unknown components/actions fail closed. */
    fun compileForRender(): GenerativeUiCompileResult {
        when (val compatibility = GenUiRendererCompatibility.check(this)) {
            GenUiRendererCompatibility.Result.Compatible -> Unit
            is GenUiRendererCompatibility.Result.LegacyFallback ->
                return GenerativeUiCompileResult.Rejected(GenerativeUiRejectReason.UNSUPPORTED_RENDERER)
        }
        if (validationStatus != GenUiValidationStatus.VALID) return GenerativeUiCompileResult.Rejected(GenerativeUiRejectReason.INVALID_SCHEMA)
        return GenerativeUiCompiler.compile("```airi-ui\n$componentTree\n```")?.let {
            GenerativeUiCompileResult.Accepted(it)
        } ?: GenerativeUiCompileResult.Rejected(GenerativeUiRejectReason.INVALID_SCHEMA)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("documentId", documentId)
        put("schemaVersion", schemaVersion)
        put("rendererVersion", rendererVersion)
        put("taskId", taskId)
        put("taskRunId", taskRunId)
        put("messageId", messageId)
        put("componentTree", componentTree)
        put("dataReferences", JSONArray().also { array -> dataReferences.forEach { array.put(it.toJson()) } })
        put("actionDefinitions", JSONArray().also { array -> actionDefinitions.forEach { array.put(it.toJson()) } })
        put("artifactReferences", JSONArray().also { array -> artifactReferences.forEach { array.put(it.toJson()) } })
        put("validationStatus", validationStatus.name)
        put("createdAt", createdAt)
    }

    companion object {
        const val MAX_COMPONENT_TREE_CHARS = 32_000
        const val MAX_REFERENCES = 32
        const val MAX_ACTIONS = 32
        private val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,80}")

        fun fromJson(json: JSONObject): GenUiDocument {
            val data = json.optJSONArray("dataReferences") ?: JSONArray()
            val actions = json.optJSONArray("actionDefinitions") ?: JSONArray()
            val artifacts = json.optJSONArray("artifactReferences") ?: JSONArray()
            require(data.length() <= MAX_REFERENCES && actions.length() <= MAX_ACTIONS && artifacts.length() <= MAX_REFERENCES)
            return GenUiDocument(
                documentId = json.getString("documentId"),
                schemaVersion = json.getInt("schemaVersion"),
                rendererVersion = json.getString("rendererVersion"),
                taskId = json.getString("taskId"),
                taskRunId = json.getString("taskRunId"),
                messageId = json.getLong("messageId"),
                componentTree = json.getString("componentTree"),
                dataReferences = (0 until data.length()).map { GenUiDataReference.fromJson(data.getJSONObject(it)) },
                actionDefinitions = (0 until actions.length()).map { GenUiActionDefinition.fromJson(actions.getJSONObject(it)) },
                artifactReferences = (0 until artifacts.length()).map { GenUiArtifactReference.fromJson(artifacts.getJSONObject(it)) },
                validationStatus = runCatching { GenUiValidationStatus.valueOf(json.getString("validationStatus")) }.getOrDefault(GenUiValidationStatus.INVALID),
                createdAt = json.getLong("createdAt"),
            )
        }
    }
}

enum class GenUiValidationStatus { UNVALIDATED, VALID, INVALID }

data class GenUiDataReference(val key: String, val value: String) {
    init { require(key.length in 1..80 && value.length <= 500) }
    fun toJson() = JSONObject().put("key", key).put("value", value)
    companion object { fun fromJson(json: JSONObject) = GenUiDataReference(json.getString("key"), json.getString("value")) }
}

data class GenUiActionDefinition(val actionId: String, val elementId: String, val contract: String) {
    init {
        require(actionId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(elementId.matches(Regex("[A-Za-z0-9_-]{1,80}")))
        require(contract in GenUiActionContracts.ALLOWED)
    }
    fun toJson() = JSONObject().put("actionId", actionId).put("elementId", elementId).put("contract", contract)
    companion object { fun fromJson(json: JSONObject) = GenUiActionDefinition(json.getString("actionId"), json.getString("elementId"), json.getString("contract")) }
}

object GenUiActionContracts {
    val ALLOWED: Set<String> = setOf(
        "local.inspect", "local.select", "local.toggle", "local.rate",
        "tool.read", "tool.search", "approval.decide",
    )
}

data class GenUiArtifactReference(val artifactId: String, val projectId: String, val contentHash: String) {
    init { require(artifactId.isNotBlank() && projectId.isNotBlank() && contentHash.matches(Regex("[a-fA-F0-9]{64}"))) }
    fun toJson() = JSONObject().put("artifactId", artifactId).put("projectId", projectId).put("contentHash", contentHash)
    companion object { fun fromJson(json: JSONObject) = GenUiArtifactReference(json.getString("artifactId"), json.getString("projectId"), json.getString("contentHash")) }
}
