package com.airi.assistant.execution

/** Reconciles backend final text with the prefix already delivered by stream callbacks. */
internal data class StreamCompletionReconciliation(
    val finalText: String,
    val isCompatible: Boolean,
    val undeliveredTail: String,
)

internal fun reconcileStreamCompletion(
    streamedText: String,
    backendFinalText: String,
): StreamCompletionReconciliation {
    val finalText = backendFinalText.ifBlank { streamedText }
    val isCompatible = streamedText.isBlank() || finalText.startsWith(streamedText)
    return StreamCompletionReconciliation(
        finalText = finalText,
        isCompatible = isCompatible,
        undeliveredTail = if (isCompatible && finalText.length > streamedText.length) {
            finalText.substring(streamedText.length)
        } else {
            ""
        },
    )
}
