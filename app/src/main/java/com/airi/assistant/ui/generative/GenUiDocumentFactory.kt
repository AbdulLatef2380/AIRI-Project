package com.airi.assistant.ui.generative

/** Builds the durable envelope from the already accepted strict compiler result. */
object GenUiDocumentFactory {
    fun fromResponse(
        response: String,
        documentId: String,
        taskId: String,
        taskRunId: String,
        messageId: Long,
        rendererVersion: String,
        artifactReferences: List<GenUiArtifactReference> = emptyList(),
        createdAt: Long = System.currentTimeMillis(),
    ): GenUiDocument? {
        val compiled = GenerativeUiCompiler.compileDetailed(response) as? GenerativeUiCompileResult.Accepted ?: return null
        val open = response.indexOf("```airi-ui", ignoreCase = true)
        if (open < 0) return null
        val payloadStart = open + "```airi-ui".length
        val close = response.indexOf("```", payloadStart)
        if (close < 0) return null
        val tree = response.substring(payloadStart, close).trim()
        // Action execution remains governed by the existing source-message gate. The
        // durable envelope records the component tree and artifact references only;
        // no model-provided callback is promoted into executable authority here.
        return GenUiDocument(
            documentId = documentId,
            schemaVersion = compiled.value.document.version,
            rendererVersion = rendererVersion,
            taskId = taskId,
            taskRunId = taskRunId,
            messageId = messageId,
            componentTree = tree,
            artifactReferences = artifactReferences,
            validationStatus = GenUiValidationStatus.VALID,
            createdAt = createdAt,
        )
    }
}
