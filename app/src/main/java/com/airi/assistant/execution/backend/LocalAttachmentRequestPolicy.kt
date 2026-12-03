package com.airi.assistant.execution.backend

import com.airi.assistant.execution.ExecutionRequest

/**
 * The llama.cpp JNI boundary currently accepts text prompts only. Native cloud
 * parts must therefore be staged as text or handled by a dedicated local vision
 * adapter before this backend is invoked.
 */
internal object LocalAttachmentRequestPolicy {
    fun rejectionReason(request: ExecutionRequest): String? {
        if (request.imageParts.isNotEmpty() || request.inlineDataParts.isNotEmpty()) {
            return "Local llama.cpp requires attachments to be staged into localPrompt before inference."
        }
        return null
    }
}
