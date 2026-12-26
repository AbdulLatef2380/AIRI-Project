package com.airi.assistant.attachments

/**
 * Makes verified generated files visible in chat. The chat builds file cards from
 * `airi://artifact/<id>` links, so a file must not depend on the model writing one.
 */
object GeneratedArtifactLinks {
    fun append(answer: String, receipts: List<GeneratedArtifactReceipt>): String {
        val missing = receipts.distinctBy { it.artifactId }.filterNot { receipt ->
            Regex("airi://artifact/" + Regex.escape(receipt.artifactId) + "(?![A-Za-z0-9_-])").containsMatchIn(answer)
        }
        if (missing.isEmpty()) return answer
        val links = missing.joinToString("\n") { receipt ->
            val label = receipt.fileName.replace(Regex("[\\[\\]()]"), "_")
            "[$label](airi://artifact/${receipt.artifactId})"
        }
        return if (answer.isBlank()) links else "${answer.trimEnd()}\n\n$links"
    }
}
